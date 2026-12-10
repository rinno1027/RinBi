package org.rin.schedule;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.quartz.CronExpression;
import org.quartz.CronScheduleBuilder;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.rin.admin.dto.PageResult;
import org.rin.auth.AuthUser;
import org.rin.config.AgentProperties;
import org.rin.db.DataSourceDefinition;
import org.rin.db.DatabaseRegistry;
import org.rin.exception.BadRequestException;
import org.rin.exception.ForbiddenException;
import org.rin.exception.NotFoundException;
import org.rin.report.ReportService;
import org.rin.report.ReportTemplateStore;
import org.rin.report.dto.ReportPlan;
import org.rin.report.entity.ReportFileEntity;
import org.rin.report.entity.ReportTemplateEntity;
import org.rin.report.mapper.ReportFileMapper;
import org.rin.schedule.dto.ReportScheduleCreateRequest;
import org.rin.schedule.dto.ReportScheduleRecordView;
import org.rin.schedule.dto.ReportScheduleUpdateRequest;
import org.rin.schedule.dto.ReportScheduleView;
import org.rin.schedule.entity.ReportScheduleEntity;
import org.rin.schedule.entity.ReportScheduleRecordEntity;
import org.rin.schedule.mapper.ReportScheduleMapper;
import org.rin.schedule.mapper.ReportScheduleRecordMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 报表定时任务管理：创建、分页查询、修改执行时间、暂停/恢复、删除、
 * 立即生成与历史记录。
 *
 * <p>任务复用报表收藏同款的模板快照与无参数取数计划；Quartz 只负责按
 * Cron 触发，真正的取数与 Excel 回填由 {@link ReportScheduleRunner} 完成，
 * 全程不调用模型。</p>
 */
@Service
public class ReportScheduleService {

    private static final Logger log = LoggerFactory.getLogger(ReportScheduleService.class);
    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_TITLE_LENGTH = 200;
    private static final int MAX_SUMMARY_LENGTH = 1000;
    private static final String JOB_GROUP = "report-schedule";
    private static final String TRIGGER_GROUP = "report-schedule";
    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_PAUSED = "PAUSED";

    @Autowired
    private ReportScheduleMapper scheduleMapper;

    @Autowired
    private ReportScheduleRecordMapper recordMapper;

    @Autowired
    private ReportScheduleStore scheduleStore;

    @Autowired
    private ReportScheduleRunner runner;

    @Autowired
    private ReportFileMapper fileMapper;

    @Autowired
    private ReportTemplateStore templateStore;

    @Autowired
    private ReportService reportService;

    @Autowired
    private DatabaseRegistry databaseRegistry;

    @Autowired
    private AgentProperties properties;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Scheduler scheduler;

    /**
     * 从一次报表生成结果创建定时任务。
     */
    public ReportScheduleView create(AuthUser actor, ReportScheduleCreateRequest request) {
        if (actor == null || actor.id() == null) {
            throw new ForbiddenException("请先登录");
        }
        if (request == null || request.getFileId() == null) {
            throw new BadRequestException("请提供要创建定时任务的报表文件");
        }
        int maxPerUser = positive(properties.getSchedule().getMaxPerUser(), 20);
        long existing = scheduleMapper.countByUser(actor.id());
        if (existing >= maxPerUser) {
            throw new BadRequestException("每个用户最多创建 " + maxPerUser
                    + " 个定时任务，请先删除不再使用的任务");
        }
        String cron = normalizeCron(request.getCronExpression());
        String zoneId = resolveZone(request.getZoneId());
        validateCron(cron, zoneId);

        ReportFileEntity file = fileMapper.selectById(request.getFileId());
        if (file == null || file.getUserId() == null || !file.getUserId().equals(actor.id())) {
            throw new NotFoundException("报表文件不存在或无权访问");
        }
        ReportTemplateEntity template = findTemplate(actor.id(), file);
        if (template == null) {
            throw new BadRequestException("原报表模板已不存在，无法创建定时任务");
        }
        String planJson = StringUtils.hasText(file.getPlanJson())
                ? file.getPlanJson() : template.getPlanJson();
        if (!StringUtils.hasText(planJson)) {
            throw new BadRequestException("当前报表缺少可复用的取数计划，请重新生成后再创建定时任务");
        }
        ReportPlan plan = parsePlan(planJson);
        reportService.normalizePlanForSave(plan);
        ensureNoParams(plan);

        String databaseKey = resolveDatabaseKey(actor.id(), file, plan);
        DataSourceDefinition definition = databaseRegistry.requireOwned(actor.id(), databaseKey);
        String modelName = defaultValue(file.getModelName(), "未知模型");
        String title = buildTitle(request.getTitle(), modelName, template.getTemplateName());
        if (scheduleMapper.countByUserAndTitle(actor.id(), title) > 0) {
            throw new BadRequestException("该任务已存在");
        }

        byte[] templateBytes = templateStore.read(template);
        String storedName = scheduleStore.saveTemplate(template.getTemplateName(), templateBytes);

        ReportScheduleEntity entity = new ReportScheduleEntity();
        entity.setUserId(actor.id());
        entity.setTitle(title);
        entity.setCronExpression(cron);
        entity.setZoneId(zoneId);
        entity.setStatus(STATUS_ACTIVE);
        entity.setTemplateName(template.getTemplateName());
        entity.setTemplateStoredName(storedName);
        entity.setTemplateContentType(template.getContentType());
        entity.setDatabaseKey(definition.getKey());
        entity.setModelName(modelName);
        entity.setSummary(truncate(plan.getSummary(), MAX_SUMMARY_LENGTH));
        entity.setPlanJson(planJson);
        entity.setSourceFileId(file.getId());
        entity.setRunCount(0);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(entity.getCreatedAt());
        try {
            scheduleMapper.insert(entity);
        } catch (RuntimeException e) {
            scheduleStore.deleteTemplate(entity);
            log.error("保存定时任务失败: userId={}, fileId={}", actor.id(), file.getId(), e);
            throw new BadRequestException("保存定时任务失败：" + safeMessage(e));
        }
        try {
            scheduleJob(entity);
        } catch (RuntimeException e) {
            scheduleMapper.deleteById(entity.getId());
            scheduleStore.deleteTemplate(entity);
            log.error("注册 Quartz 定时任务失败: scheduleId={}", entity.getId(), e);
            throw new BadRequestException("注册定时任务失败：" + safeMessage(e));
        }
        log.info("报表定时任务已创建: userId={}, scheduleId={}, cron={}, database={}, fileId={}",
                actor.id(), entity.getId(), cron, definition.getKey(), file.getId());
        return toView(entity, definition.getName(), nextRunAt(entity.getId()));
    }

    /**
     * 分页查询：普通用户只看自己的任务，管理员查看全部用户。
     */
    public PageResult<ReportScheduleView> list(AuthUser actor, int page, int size,
                                               String keyword, String status) {
        if (actor == null || actor.id() == null) {
            throw new ForbiddenException("请先登录");
        }
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        Long userId = actor.isAdmin() ? null : actor.id();
        String keywordTerm = trimToNull(keyword);
        String statusTerm = normalizeStatus(status);
        long total = scheduleMapper.countPage(userId, keywordTerm, statusTerm);
        List<ReportScheduleView> items = new ArrayList<>();
        if (total > 0) {
            Map<String, String> databaseNames = databaseNames(actor);
            int offset = (safePage - 1) * safeSize;
            for (ReportScheduleEntity entity : scheduleMapper.selectPage(
                    userId, keywordTerm, statusTerm, offset, safeSize)) {
                items.add(toView(entity, databaseNames.get(entity.getDatabaseKey()),
                        nextRunAt(entity.getId())));
            }
        }
        return PageResult.of(items, total, safePage, safeSize);
    }


    public ReportScheduleView detail(AuthUser actor, Long scheduleId) {
        ReportScheduleEntity entity = requireAccessible(actor, scheduleId);
        return toView(entity, databaseNames(actor).get(entity.getDatabaseKey()),
                nextRunAt(entity.getId()));
    }

    /**
     * 任务执行历史分页。
     */
    public PageResult<ReportScheduleRecordView> records(AuthUser actor, Long scheduleId,
                                                        int page, int size) {
        requireAccessible(actor, scheduleId);
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        long total = recordMapper.countBySchedule(scheduleId);
        List<ReportScheduleRecordView> items = new ArrayList<>();
        if (total > 0) {
            int offset = (safePage - 1) * safeSize;
            for (ReportScheduleRecordEntity entity : recordMapper.selectPageBySchedule(
                    scheduleId, offset, safeSize)) {
                items.add(toRecordView(entity));
            }
        }
        return PageResult.of(items, total, safePage, safeSize);
    }

    /**
     * 修改执行时间：重新校验 Cron 与最小间隔，并重新注册触发器。
     */
    public ReportScheduleView updateCron(AuthUser actor, Long scheduleId,
                                         ReportScheduleUpdateRequest request) {
        ReportScheduleEntity entity = requireAccessible(actor, scheduleId);
        if (request == null) {
            throw new BadRequestException("请提供新的 Cron 表达式");
        }
        String cron = normalizeCron(request.getCronExpression());
        String zoneId = StringUtils.hasText(request.getZoneId())
                ? resolveZone(request.getZoneId()) : resolveZone(entity.getZoneId());
        validateCron(cron, zoneId);
        reschedule(entity, cron, zoneId);
        ReportScheduleEntity update = new ReportScheduleEntity();
        update.setId(entity.getId());
        update.setCronExpression(cron);
        update.setZoneId(zoneId);
        update.setUpdatedAt(LocalDateTime.now());
        scheduleMapper.updateById(update);
        entity.setCronExpression(cron);
        entity.setZoneId(zoneId);
        log.info("报表定时任务执行时间已修改: userId={}, scheduleId={}, cron={}",
                actor.id(), entity.getId(), cron);
        return toView(entity, databaseNames(actor).get(entity.getDatabaseKey()),
                nextRunAt(entity.getId()));
    }

    /**
     * 暂停任务：保留任务与历史，仅停止后续触发。
     */
    public ReportScheduleView pause(AuthUser actor, Long scheduleId) {
        ReportScheduleEntity entity = requireAccessible(actor, scheduleId);
        try {
            TriggerKey triggerKey = triggerKey(entity.getId());
            if (scheduler.getTrigger(triggerKey) != null) {
                scheduler.pauseTrigger(triggerKey);
            }
        } catch (SchedulerException e) {
            throw new BadRequestException("暂停定时任务失败：" + safeMessage(e));
        }
        updateStatus(entity, STATUS_PAUSED);
        return toView(entity, databaseNames(actor).get(entity.getDatabaseKey()),
                nextRunAt(entity.getId()));
    }

    /**
     * 恢复任务：如果 Quartz 触发器缺失会重新注册。
     */
    public ReportScheduleView resume(AuthUser actor, Long scheduleId) {
        ReportScheduleEntity entity = requireAccessible(actor, scheduleId);
        try {
            TriggerKey triggerKey = triggerKey(entity.getId());
            if (scheduler.getTrigger(triggerKey) == null) {
                // 触发器缺失时重新注册；先标记为 ACTIVE，避免 scheduleJob 又把它暂停。
                entity.setStatus(STATUS_ACTIVE);
                scheduleJob(entity);
            } else {
                scheduler.resumeTrigger(triggerKey);
            }
        } catch (SchedulerException e) {
            throw new BadRequestException("恢复定时任务失败：" + safeMessage(e));
        }
        updateStatus(entity, STATUS_ACTIVE);
        return toView(entity, databaseNames(actor).get(entity.getDatabaseKey()),
                nextRunAt(entity.getId()));
    }


    /**
     * 立即生成一次：同步执行并返回本次生成记录，便于前端立即下载。
     */
    public ReportScheduleRecordView runNow(AuthUser actor, Long scheduleId) {
        requireAccessible(actor, scheduleId);
        ReportScheduleRunner.ExecutionResult result = runner.execute(scheduleId, "MANUAL");
        ReportScheduleRecordEntity record = result.recordId() == null
                ? null : recordMapper.selectById(result.recordId());
        if (record == null) {
            throw new BadRequestException(result.message());
        }
        if (!result.success()) {
            throw new BadRequestException("定时任务生成失败：" + result.message());
        }
        return toRecordView(record);
    }

    /**
     * 删除任务：同时删除 Quartz 任务、执行历史与模板快照。
     */
    public void delete(AuthUser actor, Long scheduleId) {
        ReportScheduleEntity entity = requireAccessible(actor, scheduleId);
        try {
            scheduler.deleteJob(jobKey(entity.getId()));
        } catch (SchedulerException e) {
            log.warn("删除 Quartz 任务失败（继续删除数据库记录）: scheduleId={}, error={}",
                    entity.getId(), e.getMessage());
        }
        recordMapper.delete(new LambdaQueryWrapper<ReportScheduleRecordEntity>()
                .eq(ReportScheduleRecordEntity::getScheduleId, entity.getId()));
        scheduleMapper.deleteById(entity.getId());
        scheduleStore.deleteTemplate(entity);
        log.info("报表定时任务已删除: userId={}, scheduleId={}", actor.id(), entity.getId());
    }

    public ReportScheduleEntity requireSchedule(AuthUser actor, Long scheduleId) {
        return requireAccessible(actor, scheduleId);
    }

    public Path resolveTemplatePath(AuthUser actor, Long scheduleId) {
        return scheduleStore.resolvePath(requireAccessible(actor, scheduleId));
    }

    /**
     * 校验下载生成文件：管理员可下载任意用户任务生成的文件。
     */
    public ReportFileEntity requireRecordFile(AuthUser actor, Long scheduleId, Long recordId) {
        ReportScheduleEntity schedule = requireAccessible(actor, scheduleId);
        ReportScheduleRecordEntity record = recordId == null ? null : recordMapper.selectById(recordId);
        if (record == null || !scheduleId.equals(record.getScheduleId()) || record.getFileId() == null) {
            throw new NotFoundException("生成记录不存在或没有可下载的报表文件");
        }
        return reportService.requireFile(schedule.getUserId(), record.getFileId());
    }

    /**
     * 应用启动时同步数据库中的任务到 Quartz（用于数据库迁移或 Quartz 表被清空后恢复）。
     */
    public void restoreAll() {
        List<ReportScheduleEntity> schedules = scheduleMapper.selectList(null);
        for (ReportScheduleEntity entity : schedules) {
            try {
                TriggerKey triggerKey = triggerKey(entity.getId());
                if (scheduler.getTrigger(triggerKey) == null) {
                    scheduleJob(entity);
                    log.info("已恢复报表定时任务: scheduleId={}, cron={}, status={}",
                            entity.getId(), entity.getCronExpression(), entity.getStatus());
                }
            } catch (RuntimeException | SchedulerException e) {
                log.warn("恢复报表定时任务失败: scheduleId={}, error={}",
                        entity.getId(), safeMessage(e));
            }
        }
    }


    private void scheduleJob(ReportScheduleEntity entity) {
        try {
            JobDetail job = JobBuilder.newJob(ReportScheduleJob.class)
                    .withIdentity(jobKey(entity.getId()))
                    .usingJobData(ReportScheduleJob.SCHEDULE_ID_KEY, entity.getId())
                    .storeDurably()
                    .build();
            Trigger trigger = buildTrigger(entity, job.getKey());
            // 先注册/替换持久化 JobDetail，再注册或替换触发器；
            // 兼容“Job 还在、触发器被清理”以及重复恢复的场景。
            scheduler.addJob(job, true);
            if (scheduler.getTrigger(triggerKey(entity.getId())) == null) {
                scheduler.scheduleJob(trigger);
            } else {
                scheduler.rescheduleJob(triggerKey(entity.getId()), trigger);
            }
            if (STATUS_PAUSED.equalsIgnoreCase(entity.getStatus())) {
                scheduler.pauseTrigger(triggerKey(entity.getId()));
            }
        } catch (SchedulerException e) {
            throw new BadRequestException("注册定时任务失败：" + safeMessage(e));
        }
    }

    private void reschedule(ReportScheduleEntity entity, String cron, String zoneId) {
        try {
            TriggerKey triggerKey = triggerKey(entity.getId());
            Trigger existing = scheduler.getTrigger(triggerKey);
            if (existing == null) {
                ReportScheduleEntity copy = new ReportScheduleEntity();
                copy.setId(entity.getId());
                copy.setCronExpression(cron);
                copy.setZoneId(zoneId);
                copy.setStatus(entity.getStatus());
                scheduleJob(copy);
                return;
            }
            Trigger trigger = buildTrigger(entity, jobKey(entity.getId()), cron, zoneId);
            scheduler.rescheduleJob(triggerKey, trigger);
            if (STATUS_PAUSED.equalsIgnoreCase(entity.getStatus())) {
                scheduler.pauseTrigger(triggerKey);
            }
        } catch (SchedulerException e) {
            throw new BadRequestException("修改定时任务执行时间失败：" + safeMessage(e));
        }
    }

    private Trigger buildTrigger(ReportScheduleEntity entity, JobKey jobKey) {
        return buildTrigger(entity, jobKey, entity.getCronExpression(), entity.getZoneId());
    }

    private Trigger buildTrigger(ReportScheduleEntity entity, JobKey jobKey,
                                 String cron, String zoneId) {
        return TriggerBuilder.newTrigger()
                .withIdentity(triggerKey(entity.getId()))
                .forJob(jobKey)
                .withSchedule(CronScheduleBuilder.cronSchedule(cron)
                        .inTimeZone(java.util.TimeZone.getTimeZone(ZoneId.of(zoneId)))
                        .withMisfireHandlingInstructionDoNothing())
                .build();
    }

    private void updateStatus(ReportScheduleEntity entity, String status) {
        ReportScheduleEntity update = new ReportScheduleEntity();
        update.setId(entity.getId());
        update.setStatus(status);
        update.setUpdatedAt(LocalDateTime.now());
        scheduleMapper.updateById(update);
        entity.setStatus(status);
    }

    /**
     * 校验 Cron 表达式，并计算前两次触发间隔，屏蔽每秒/每分钟等高频任务。
     */
    private void validateCron(String cron, String zoneId) {
        CronExpression expression;
        try {
            expression = new CronExpression(cron);
        } catch (Exception e) {
            throw new BadRequestException("Cron 表达式不合法，请使用 Quartz 格式（秒 分 时 日 月 周）");
        }
        expression.setTimeZone(java.util.TimeZone.getTimeZone(ZoneId.of(zoneId)));
        Date first = expression.getNextValidTimeAfter(new Date());
        if (first == null) {
            throw new BadRequestException("Cron 表达式之后不会再触发，请检查日期与星期设置");
        }
        Date second = expression.getNextValidTimeAfter(first);
        if (second == null) {
            throw new BadRequestException("Cron 表达式至少需要可以重复触发");
        }
        int minMinutes = positive(properties.getSchedule().getMinIntervalMinutes(), 5);
        long minimumMillis = minMinutes * 60_000L;
        if (second.getTime() - first.getTime() < minimumMillis) {
            throw new BadRequestException("定时任务执行频率过高，最小执行间隔为 " + minMinutes
                    + " 分钟；如需更高频率请调整 agent.schedule.min-interval-minutes");
        }
    }

    private String normalizeCron(String cron) {
        String value = trimToNull(cron);
        if (value == null) {
            throw new BadRequestException("请填写 Cron 表达式");
        }
        if (value.length() > 200) {
            throw new BadRequestException("Cron 表达式不能超过 200 个字符");
        }
        return value;
    }

    private String resolveZone(String zoneId) {
        String value = trimToNull(zoneId);
        if (value == null) {
            value = trimToNull(properties.getSchedule().getZone());
        }
        if (value == null) {
            value = "Asia/Shanghai";
        }
        try {
            return ZoneId.of(value).getId();
        } catch (RuntimeException e) {
            throw new BadRequestException("时区不合法: " + value);
        }
    }


    private ReportScheduleEntity requireAccessible(AuthUser actor, Long scheduleId) {
        if (actor == null || actor.id() == null) {
            throw new ForbiddenException("请先登录");
        }
        ReportScheduleEntity entity = scheduleId == null ? null : scheduleMapper.selectById(scheduleId);
        if (entity == null) {
            throw new NotFoundException("定时任务不存在或已被删除");
        }
        if (!actor.isAdmin() && !actor.id().equals(entity.getUserId())) {
            throw new ForbiddenException("无权访问该定时任务");
        }
        return entity;
    }

    private ReportTemplateEntity findTemplate(Long userId, ReportFileEntity file) {
        if (file.getTemplateId() != null) {
            ReportTemplateEntity template = templateStore.findById(userId, file.getTemplateId());
            if (template != null) {
                return template;
            }
        }
        return StringUtils.hasText(file.getConversationId())
                ? templateStore.findByConversation(userId, file.getConversationId()) : null;
    }

    private String resolveDatabaseKey(Long userId, ReportFileEntity file, ReportPlan plan) {
        String key = normalize(file.getDatabaseKey());
        if (key == null) {
            key = normalize(plan.getDatabase());
        }
        if (key == null) {
            throw new BadRequestException("当前报表未记录实际执行的数据源，无法创建定时任务");
        }
        return databaseRegistry.requireOwned(userId, key).getKey();
    }

    private ReportPlan parsePlan(String json) {
        try {
            ReportPlan plan = objectMapper.readValue(json, ReportPlan.class);
            if (plan == null) {
                throw new BadRequestException("报表计划为空");
            }
            return plan;
        } catch (BadRequestException e) {
            throw e;
        } catch (Exception e) {
            log.warn("解析定时任务报表计划失败: {}", e.getMessage());
            throw new BadRequestException("报表计划已损坏，请重新生成报表后再创建定时任务");
        }
    }

    private void ensureNoParams(ReportPlan plan) {
        if (plan.getSqls() == null) {
            return;
        }
        for (ReportPlan.SqlSpec spec : plan.getSqls()) {
            if (spec != null && spec.getParams() != null && !spec.getParams().isEmpty()) {
                throw new BadRequestException("当前报表包含输入参数，无法创建定时任务；"
                        + "请在报表生成时关闭“启用查询参数”，让模型生成不带参数的 SQL 后再试");
            }
        }
    }

    private Map<String, String> databaseNames(AuthUser actor) {
        Map<String, String> names = new HashMap<>();
        try {
            for (DataSourceDefinition definition : databaseRegistry.listForUser(actor.id())) {
                names.put(definition.getKey(), definition.getName());
            }
        } catch (RuntimeException e) {
            log.debug("读取数据源名称失败，将回退显示 key: {}", e.getMessage());
        }
        return names;
    }

    private LocalDateTime nextRunAt(Long scheduleId) {
        try {
            Trigger trigger = scheduler.getTrigger(triggerKey(scheduleId));
            Date next = trigger == null ? null : trigger.getNextFireTime();
            if (next == null) {
                return null;
            }
            return LocalDateTime.ofInstant(Instant.ofEpochMilli(next.getTime()), ZoneId.systemDefault());
        } catch (SchedulerException e) {
            log.debug("读取定时任务下次执行时间失败: scheduleId={}, error={}",
                    scheduleId, e.getMessage());
            return null;
        }
    }


    private ReportScheduleView toView(ReportScheduleEntity entity, String databaseName,
                                      LocalDateTime nextRunAt) {
        String database = entity.getDatabaseKey();
        return ReportScheduleView.builder()
                .scheduleId(entity.getId())
                .title(entity.getTitle())
                .cronExpression(entity.getCronExpression())
                .zoneId(entity.getZoneId())
                .status(entity.getStatus())
                .templateName(entity.getTemplateName())
                .templateDownloadUrl("/api/report/schedules/" + entity.getId() + "/template")
                .database(database)
                .databaseName(StringUtils.hasText(databaseName) ? databaseName : database)
                .modelName(entity.getModelName())
                .summary(entity.getSummary())
                .runCount(entity.getRunCount())
                .lastRunAt(entity.getLastRunAt())
                .lastStatus(entity.getLastStatus())
                .lastError(entity.getLastError())
                .nextRunAt(nextRunAt)
                .createdAt(entity.getCreatedAt())
                .userId(entity.getUserId())
                .ownerUsername(entity.getOwnerUsername())
                .ownerDisplayName(entity.getOwnerDisplayName())
                .build();
    }

    private ReportScheduleRecordView toRecordView(ReportScheduleRecordEntity entity) {
        String downloadUrl = entity.getFileId() == null ? null
                : "/api/report/schedules/" + entity.getScheduleId()
                + "/records/" + entity.getId() + "/file";
        return ReportScheduleRecordView.builder()
                .recordId(entity.getId())
                .scheduleId(entity.getScheduleId())
                .triggerType(entity.getTriggerType())
                .status(entity.getStatus())
                .message(entity.getMessage())
                .fileId(entity.getFileId())
                .fileName(entity.getFileName())
                .fileDownloadUrl(downloadUrl)
                .rowCount(entity.getRowCount())
                .elapsedMs(entity.getElapsedMs())
                .startedAt(entity.getStartedAt())
                .finishedAt(entity.getFinishedAt())
                .createdAt(entity.getCreatedAt())
                .build();
    }

    private JobKey jobKey(Long scheduleId) {
        return JobKey.jobKey("report-schedule-" + scheduleId, JOB_GROUP);
    }

    private TriggerKey triggerKey(Long scheduleId) {
        return TriggerKey.triggerKey("report-schedule-trigger-" + scheduleId, TRIGGER_GROUP);
    }

    /**
     * 任务名称：用户未填写时沿用“模板名称_模型名称定时报表”。
     */
    private String buildTitle(String requested, String modelName, String templateName) {
        String value = trimToNull(requested);
        if (value != null) {
            if (value.length() > MAX_TITLE_LENGTH) {
                throw new BadRequestException("任务名称不能超过 " + MAX_TITLE_LENGTH + " 个字符");
            }
            return value;
        }
        String template = defaultValue(templateName, "未命名模板");
        String model = defaultValue(modelName, "未知模型");
        String suffix = "定时报表";
        String prefix = template + "_" + model;
        int maxPrefix = Math.max(1, MAX_TITLE_LENGTH - suffix.length());
        if (prefix.length() > maxPrefix) {
            prefix = prefix.substring(0, maxPrefix);
        }
        return prefix + suffix;
    }

    private String normalizeStatus(String status) {
        String value = trimToNull(status);
        if (value == null || "all".equalsIgnoreCase(value)) {
            return null;
        }
        return switch (value.toUpperCase(Locale.ROOT)) {
            case STATUS_ACTIVE, "ENABLED", "1" -> STATUS_ACTIVE;
            case STATUS_PAUSED, "STOPPED", "DISABLED", "0" -> STATUS_PAUSED;
            default -> throw new BadRequestException("不支持的任务状态筛选: " + status);
        };
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String trimToNull(String value) {
        return normalize(value);
    }

    private static String defaultValue(String value, String fallback) {
        String normalized = normalize(value);
        return normalized == null ? fallback : normalized;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    private static String safeMessage(Throwable error) {
        String message = error == null ? null : error.getMessage();
        if (message == null || message.isBlank()) {
            message = error == null ? "未知错误" : error.getClass().getSimpleName();
        }
        return message.length() > 300 ? message.substring(0, 300) + "..." : message;
    }

    private static int positive(Integer value, int fallback) {
        return value == null || value <= 0 ? fallback : value;
    }
}


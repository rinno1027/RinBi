package org.rin.schedule;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.rin.agent.dto.ChatResponse;
import org.rin.exception.BadRequestException;
import org.rin.report.ReportService;
import org.rin.report.dto.ReportFileInfo;
import org.rin.report.dto.ReportPlan;
import org.rin.schedule.entity.ReportScheduleEntity;
import org.rin.schedule.entity.ReportScheduleRecordEntity;
import org.rin.schedule.mapper.ReportScheduleMapper;
import org.rin.schedule.mapper.ReportScheduleRecordMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * 执行一次定时任务：复用创建任务时保存的模板快照与无参数取数计划，
 * 直接执行只读 SQL、回填 Excel 并保存文件，不调用模型。
 *
 * <p>Quartz 触发与用户点击「立即生成」共用本类；每次执行都会写入
 * {@code report_schedule_record}，便于用户在任务界面查看历史生成结果。</p>
 */
@Component
public class ReportScheduleRunner {

    private static final Logger log = LoggerFactory.getLogger(ReportScheduleRunner.class);
    private static final int MAX_MESSAGE_LENGTH = 1000;

    @Autowired
    private ReportScheduleMapper scheduleMapper;

    @Autowired
    private ReportScheduleRecordMapper recordMapper;

    @Autowired
    private ReportScheduleStore scheduleStore;

    @Autowired
    private ReportService reportService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    @Qualifier(ScheduleExecutorConfig.EXECUTOR_BEAN_NAME)
    private Executor reportScheduleExecutor;

    /**
     * 已提交或正在执行的定时任务 ID。Quartz 只负责触发，实际执行提交到专用
     * 线程池；在提交阶段就占用任务 ID，可确保同一任务最多只有一个排队/执行中的
     * 作业，避免任务耗时较长时多次触发在队列中堆积。
     */
    private final Set<Long> runningSchedules = ConcurrentHashMap.newKeySet();

    /**
     * 执行任务并记录历史；业务失败不会抛出异常，而是通过返回值与历史记录反馈。
     *
     * <p>该同步方法供「立即生成」使用；定时触发请调用
     * {@link #submitScheduled(Long)}，不要在 Quartz 线程中直接执行。</p>
     */
    public ExecutionResult execute(Long scheduleId, String triggerType) {
        ReportScheduleEntity schedule = scheduleId == null ? null : scheduleMapper.selectById(scheduleId);
        if (schedule == null) {
            return new ExecutionResult(false, null, null, null, null, "定时任务不存在或已被删除");
        }
        Long runningId = schedule.getId();
        if (!runningSchedules.add(runningId)) {
            log.warn("定时任务正在执行，本次触发跳过: scheduleId={}, trigger={}",
                    runningId, triggerType);
            return new ExecutionResult(false, null, null, null, null,
                    "任务正在执行，本次触发已跳过");
        }
        try {
            return executeLocked(schedule, triggerType);
        } finally {
            runningSchedules.remove(runningId);
        }
    }

    /**
     * 将定时触发提交到专用线程池，立即返回。
     *
     * <p>提交前先占用任务 ID：若同一任务已在排队或执行，则本次触发直接跳过。
     * 线程池队列满时同样跳过并释放占用，不影响 Quartz 调度线程。</p>
     *
     * @return 是否成功提交
     */
    public boolean submitScheduled(Long scheduleId) {
        if (scheduleId == null) {
            log.warn("定时任务缺少 scheduleId，已跳过");
            return false;
        }
        if (!runningSchedules.add(scheduleId)) {
            log.warn("定时任务正在执行或排队中，本次触发跳过: scheduleId={}", scheduleId);
            return false;
        }
        try {
            reportScheduleExecutor.execute(() -> runScheduled(scheduleId));
            return true;
        } catch (RejectedExecutionException e) {
            runningSchedules.remove(scheduleId);
            log.error("定时任务执行线程池已满，本次触发跳过: scheduleId={}", scheduleId, e);
            return false;
        }
    }

    private void runScheduled(Long scheduleId) {
        try {
            ExecutionResult result = executeSubmitted(scheduleId, "SCHEDULED");
            if (!result.success()) {
                log.warn("定时任务执行未成功: scheduleId={}, message={}",
                        scheduleId, result.message());
            }
        } catch (RuntimeException e) {
            log.error("定时任务执行异常: scheduleId={}", scheduleId, e);
        } finally {
            runningSchedules.remove(scheduleId);
        }
    }

    private ExecutionResult executeSubmitted(Long scheduleId, String triggerType) {
        ReportScheduleEntity schedule = scheduleMapper.selectById(scheduleId);
        if (schedule == null) {
            return new ExecutionResult(false, null, null, null, null, "定时任务不存在或已被删除");
        }
        return executeLocked(schedule, triggerType);
    }

    private ExecutionResult executeLocked(ReportScheduleEntity schedule, String triggerType) {
        LocalDateTime startedAt = LocalDateTime.now();
        long startMs = System.currentTimeMillis();
        ReportScheduleRecordEntity record = new ReportScheduleRecordEntity();
        record.setScheduleId(schedule.getId());
        record.setUserId(schedule.getUserId());
        record.setTriggerType(triggerType);
        record.setStartedAt(startedAt);
        try {
            ReportPlan plan = parsePlan(schedule.getPlanJson());
            reportService.normalizePlanForSave(plan);
            ensureNoParams(plan);
            byte[] templateBytes = scheduleStore.read(schedule);
            ChatResponse response = reportService.renderSavedPlan(schedule.getUserId(),
                    schedule.getId(), schedule.getDatabaseKey(), schedule.getModelName(),
                    schedule.getTemplateName(), templateBytes, plan);
            ReportFileInfo file = response == null ? null : response.getReport();
            if (file == null || file.getFileId() == null) {
                throw new BadRequestException("后端未返回报表文件");
            }
            long elapsed = System.currentTimeMillis() - startMs;
            record.setStatus("SUCCESS");
            record.setFileId(file.getFileId());
            record.setFileName(file.getFileName());
            record.setRowCount(response.getRowCount());
            record.setElapsedMs(elapsed);
            record.setMessage("报表生成成功");
            record.setFinishedAt(LocalDateTime.now());
            saveRecord(record);
            updateSchedule(schedule, startedAt, "SUCCESS", null);
            log.info("定时任务执行成功: scheduleId={}, userId={}, trigger={}, fileId={}, elapsed={}ms",
                    schedule.getId(), schedule.getUserId(), triggerType, file.getFileId(), elapsed);
            return new ExecutionResult(true, record.getId(), file.getFileId(), file.getFileName(),
                    response.getRowCount(), "报表生成成功");
        } catch (RuntimeException e) {
            String message = safeMessage(e);
            long elapsed = System.currentTimeMillis() - startMs;
            record.setStatus("FAILED");
            record.setElapsedMs(elapsed);
            record.setMessage(message);
            record.setFinishedAt(LocalDateTime.now());
            saveRecord(record);
            updateSchedule(schedule, startedAt, "FAILED", message);
            log.warn("定时任务执行失败: scheduleId={}, userId={}, trigger={}, error={}",
                    schedule.getId(), schedule.getUserId(), triggerType, message);
            return new ExecutionResult(false, record.getId(), null, null, null, message);
        }
    }

    private ReportPlan parsePlan(String json) {
        if (json == null || json.isBlank()) {
            throw new BadRequestException("定时任务缺少可复用的取数计划");
        }
        try {
            ReportPlan plan = objectMapper.readValue(json, ReportPlan.class);
            if (plan == null) {
                throw new BadRequestException("定时任务的取数计划为空");
            }
            return plan;
        } catch (BadRequestException e) {
            throw e;
        } catch (Exception e) {
            throw new BadRequestException("定时任务的取数计划已损坏，请删除后重新创建");
        }
    }

    private void ensureNoParams(ReportPlan plan) {
        if (plan.getSqls() == null) {
            return;
        }
        for (ReportPlan.SqlSpec spec : plan.getSqls()) {
            if (spec != null && spec.getParams() != null && !spec.getParams().isEmpty()) {
                throw new BadRequestException("定时任务的 SQL 含有输入参数，无法自动执行；"
                        + "请在报表生成时关闭“启用查询参数”后重新创建任务");
            }
        }
    }

    private void saveRecord(ReportScheduleRecordEntity record) {
        record.setCreatedAt(record.getFinishedAt() == null ? LocalDateTime.now() : record.getFinishedAt());
        try {
            recordMapper.insert(record);
        } catch (RuntimeException e) {
            log.warn("写入定时任务执行记录失败: scheduleId={}", record.getScheduleId(), e);
        }
    }

    private void updateSchedule(ReportScheduleEntity schedule, LocalDateTime runAt,
                                String status, String error) {
        // 显式 set：MyBatis-Plus 默认忽略 null 字段，成功后需要把上一次的 last_error 清空。
        LambdaUpdateWrapper<ReportScheduleEntity> update = new LambdaUpdateWrapper<>();
        update.eq(ReportScheduleEntity::getId, schedule.getId())
                .set(ReportScheduleEntity::getRunCount,
                        (schedule.getRunCount() == null ? 0 : schedule.getRunCount()) + 1)
                .set(ReportScheduleEntity::getLastRunAt, runAt)
                .set(ReportScheduleEntity::getLastStatus, status)
                .set(ReportScheduleEntity::getLastError,
                        error == null ? null : truncate(error, 1000))
                .set(ReportScheduleEntity::getUpdatedAt, LocalDateTime.now());
        try {
            scheduleMapper.update(null, update);
        } catch (RuntimeException e) {
            // 运行统计失败不影响已生成的文件
            log.warn("更新定时任务运行状态失败: scheduleId={}", schedule.getId(), e);
        }
    }

    private static String safeMessage(Throwable error) {
        String message = error == null ? null : error.getMessage();
        if (message == null || message.isBlank()) {
            message = error == null ? "未知错误" : error.getClass().getSimpleName();
        }
        return truncate(message, MAX_MESSAGE_LENGTH);
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max) + "...";
    }

    /**
     * 单次执行结果。
     */
    public record ExecutionResult(boolean success, Long recordId, Long fileId, String fileName,
                                  Integer rowCount, String message) {
    }
}


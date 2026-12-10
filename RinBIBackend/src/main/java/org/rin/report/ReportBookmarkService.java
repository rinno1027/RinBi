package org.rin.report;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.rin.admin.dto.PageResult;
import org.rin.agent.dto.ChatResponse;
import org.rin.config.AgentProperties;
import org.rin.db.DataSourceDefinition;
import org.rin.db.DatabaseRegistry;
import org.rin.exception.BadRequestException;
import org.rin.exception.NotFoundException;
import org.rin.report.dto.ReportBookmarkGenerateRequest;
import org.rin.report.dto.ReportBookmarkRequest;
import org.rin.report.dto.ReportBookmarkView;
import org.rin.report.dto.ReportPlan;
import org.rin.report.dto.ReportSqlInfo;
import org.rin.report.entity.ReportBookmarkEntity;
import org.rin.report.entity.ReportFileEntity;
import org.rin.report.entity.ReportTemplateEntity;
import org.rin.report.mapper.ReportBookmarkMapper;
import org.rin.report.mapper.ReportFileMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 报表收藏：把一次成功生成的报表（模板快照 + 实际数据源 + 带占位符的计划）保存下来，
 * 之后用户只需修改参数值即可直接重新执行并导出，无需再次调用模型。
 */
@Service
public class ReportBookmarkService {

    private static final Logger log = LoggerFactory.getLogger(ReportBookmarkService.class);
    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_TITLE_LENGTH = 200;
    private static final int MAX_SUMMARY_LENGTH = 1000;

    @Autowired
    private ReportBookmarkMapper bookmarkMapper;

    @Autowired
    private ReportFileMapper fileMapper;

    @Autowired
    private ReportTemplateStore templateStore;

    @Autowired
    private ReportBookmarkStore bookmarkStore;

    @Autowired
    private ReportService reportService;

    @Autowired
    private DatabaseRegistry databaseRegistry;

    @Autowired
    private AgentProperties properties;

    @Autowired
    private ObjectMapper objectMapper;

    /**
     * 从一次报表生成结果创建收藏。
     */
    public ReportBookmarkView create(Long userId, ReportBookmarkRequest request) {
        if (request == null || request.getFileId() == null) {
            throw new BadRequestException("请提供要收藏的报表文件");
        }
        ReportFileEntity file = fileMapper.selectById(request.getFileId());
        if (file == null || file.getUserId() == null || !file.getUserId().equals(userId)) {
            throw new NotFoundException("报表文件不存在或无权访问");
        }
        ReportTemplateEntity template = findTemplate(userId, file);
        if (template == null) {
            throw new BadRequestException("原报表模板已不存在，无法收藏该结果");
        }
        String planJson = StringUtils.hasText(file.getPlanJson())
                ? file.getPlanJson() : template.getPlanJson();
        if (!StringUtils.hasText(planJson)) {
            throw new BadRequestException("当前报表缺少可复用的取数计划，请重新生成后再收藏");
        }
        ReportPlan plan = parsePlan(planJson);
        reportService.normalizePlanForSave(plan);
        String databaseKey = resolveDatabaseKey(userId, file, plan);
        DataSourceDefinition definition = databaseRegistry.requireOwned(userId, databaseKey);
        String modelName = resolveModelName(file);
        String title = resolveBookmarkTitle(userId, request.getTitle(), modelName,
                template.getTemplateName());

        byte[] templateBytes = templateStore.read(template);
        String storedName = bookmarkStore.saveTemplate(template.getTemplateName(), templateBytes);

        ReportBookmarkEntity entity = new ReportBookmarkEntity();
        entity.setUserId(userId);
        entity.setTitle(title);
        entity.setTemplateName(template.getTemplateName());
        entity.setTemplateStoredName(storedName);
        entity.setTemplateContentType(template.getContentType());
        entity.setDatabaseKey(definition.getKey());
        entity.setModelName(modelName);
        entity.setSummary(truncate(plan.getSummary(), MAX_SUMMARY_LENGTH));
        entity.setPlanJson(writePlan(plan));
        entity.setSourceFileId(file.getId());
        entity.setSourceConversationId(file.getConversationId());
        entity.setRunCount(0);
        entity.setCreatedAt(LocalDateTime.now());
        try {
            bookmarkMapper.insert(entity);
        } catch (RuntimeException e) {
            bookmarkStore.deleteTemplate(entity);
            log.error("保存报表收藏失败: userId={}, fileId={}", userId, file.getId(), e);
            throw new BadRequestException("保存报表收藏失败：" + safeMessage(e));
        }
        log.info("报表收藏已创建: userId={}, bookmarkId={}, database={}, fileId={}",
                userId, entity.getId(), definition.getKey(), file.getId());
        Map<String, String> databaseNames = new HashMap<>();
        databaseNames.put(definition.getKey(), definition.getName());
        return toView(entity, plan, databaseNames);
    }
    /**
     * 当前用户的收藏分页列表，支持收藏名称、模板、数据源与收藏时间范围过滤。
     */
    public PageResult<ReportBookmarkView> list(Long userId, int page, int size,
                                               String title, String template,
                                               String database, LocalDate startDate,
                                               LocalDate endDate) {
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        String titleTerm = normalize(title);
        String templateTerm = normalize(template);
        String databaseKey = normalize(database);
        LocalDateTime startTime = startDate == null ? null : startDate.atStartOfDay();
        // 结束日期按天包含：使用次日 0 点作为开区间上界。
        LocalDateTime endTime = endDate == null ? null : endDate.plusDays(1).atStartOfDay();
        if (startTime != null && endTime != null && !startTime.isBefore(endTime)) {
            throw new BadRequestException("收藏时间范围不合法，开始日期不能晚于结束日期");
        }
        long total = bookmarkMapper.countByUser(userId, titleTerm, templateTerm,
                databaseKey, startTime, endTime);
        List<ReportBookmarkView> items = new ArrayList<>();
        if (total > 0) {
            int offset = (safePage - 1) * safeSize;
            Map<String, String> databaseNames = databaseNames(userId);
            for (ReportBookmarkEntity entity : bookmarkMapper.selectPageByUser(
                    userId, titleTerm, templateTerm, databaseKey, startTime, endTime,
                    offset, safeSize)) {
                items.add(toView(entity, parsePlanQuietly(entity.getPlanJson()), databaseNames));
            }
        }
        return PageResult.of(items, total, safePage, safeSize);
    }

    public ReportBookmarkView detail(Long userId, Long bookmarkId) {
        ReportBookmarkEntity entity = require(userId, bookmarkId);
        return toView(entity, parsePlanQuietly(entity.getPlanJson()), databaseNames(userId));
    }

    /**
     * 删除收藏及其模板快照。
     */
    public void delete(Long userId, Long bookmarkId) {
        ReportBookmarkEntity entity = require(userId, bookmarkId);
        bookmarkMapper.deleteById(entity.getId());
        bookmarkStore.deleteTemplate(entity);
        log.info("报表收藏已删除: userId={}, bookmarkId={}", userId, bookmarkId);
    }

    /**
     * 使用用户修改后的参数值直接生成报表；不调用模型。
     */
    public ChatResponse generate(Long userId, Long bookmarkId,
                                 ReportBookmarkGenerateRequest request) {
        ReportBookmarkEntity entity = require(userId, bookmarkId);
        ReportPlan plan = parsePlan(entity.getPlanJson());
        reportService.normalizePlanForSave(plan);
        applyOverrides(plan, request);

        byte[] templateBytes = bookmarkStore.read(entity);
        ChatResponse response = reportService.renderSavedPlan(userId, bookmarkId,
                entity.getDatabaseKey(), entity.getModelName(), entity.getTemplateName(),
                templateBytes, plan);

        ReportBookmarkEntity update = new ReportBookmarkEntity();
        update.setId(entity.getId());
        update.setRunCount((entity.getRunCount() == null ? 0 : entity.getRunCount()) + 1);
        update.setLastGeneratedAt(LocalDateTime.now());
        try {
            bookmarkMapper.updateById(update);
        } catch (RuntimeException e) {
            // 运行次数不是关键数据，更新失败不影响已生成的报表
            log.warn("更新报表收藏运行次数失败: bookmarkId={}", bookmarkId, e);
        }
        return response;
    }

    public ReportBookmarkEntity require(Long userId, Long bookmarkId) {
        ReportBookmarkEntity entity = bookmarkId == null ? null : bookmarkMapper.selectById(bookmarkId);
        if (entity == null || entity.getUserId() == null || !entity.getUserId().equals(userId)) {
            throw new NotFoundException("报表收藏不存在或无权访问");
        }
        return entity;
    }

    public Path resolveTemplatePath(ReportBookmarkEntity entity) {
        return bookmarkStore.resolvePath(entity);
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
            throw new BadRequestException("当前报表未记录实际执行的数据源，无法收藏");
        }
        return databaseRegistry.requireOwned(userId, key).getKey();
    }


    /**
     * 把请求中的参数值覆盖到计划中；未知参数名直接拒绝，避免用户误改其他 SQL。
     */
    private void applyOverrides(ReportPlan plan, ReportBookmarkGenerateRequest request) {
        Map<String, String> overrides = new LinkedHashMap<>();
        if (request != null && request.getParams() != null) {
            for (ReportBookmarkGenerateRequest.ParamValue item : request.getParams()) {
                if (item == null) {
                    continue;
                }
                String name = normalize(item.getName());
                if (name == null) {
                    throw new BadRequestException("参数标识不能为空");
                }
                overrides.put(name, item.getValue() == null ? "" : item.getValue());
            }
        }
        Set<String> defined = new LinkedHashSet<>();
        for (ReportPlan.SqlSpec spec : plan.getSqls()) {
            if (spec.getParams() == null) {
                continue;
            }
            for (ReportPlan.SqlParam param : spec.getParams()) {
                defined.add(param.getName());
            }
        }
        for (String name : overrides.keySet()) {
            if (!defined.contains(name)) {
                throw new BadRequestException("未知的报表参数：" + name);
            }
        }
        if (overrides.isEmpty()) {
            return;
        }
        for (ReportPlan.SqlSpec spec : plan.getSqls()) {
            if (spec.getParams() == null) {
                continue;
            }
            for (ReportPlan.SqlParam param : spec.getParams()) {
                if (overrides.containsKey(param.getName())) {
                    param.setValue(overrides.get(param.getName()));
                }
            }
        }
    }

    private ReportBookmarkView toView(ReportBookmarkEntity entity, ReportPlan plan,
                                      Map<String, String> databaseNames) {
        List<ReportPlan.SqlParam> params = new ArrayList<>();
        List<ReportSqlInfo> sqls = new ArrayList<>();
        if (plan != null && plan.getSqls() != null) {
            Map<String, ReportPlan.SqlParam> unique = new LinkedHashMap<>();
            boolean expose = !Boolean.FALSE.equals(properties.getSql().getExposeSql());
            for (ReportPlan.SqlSpec spec : plan.getSqls()) {
                List<ReportPlan.SqlParam> specParams = spec.getParams() == null
                        ? List.of() : spec.getParams();
                for (ReportPlan.SqlParam param : specParams) {
                    if (param == null) {
                        continue;
                    }
                    unique.putIfAbsent(paramKey(param), param);
                }
                sqls.add(ReportSqlInfo.builder()
                        .alias(spec.getAlias())
                        .sql(expose ? spec.getSql() : null)
                        .params(specParams)
                        .build());
            }
            params.addAll(unique.values());
        }
        String database = entity.getDatabaseKey();
        String databaseName = databaseNames.get(database);
        return ReportBookmarkView.builder()
                .bookmarkId(entity.getId())
                .title(entity.getTitle())
                .templateName(entity.getTemplateName())
                .templateDownloadUrl("/api/report/bookmarks/" + entity.getId() + "/template")
                .database(database)
                .databaseName(StringUtils.hasText(databaseName) ? databaseName : database)
                .modelName(entity.getModelName())
                .summary(entity.getSummary())
                .params(params)
                .sqls(sqls)
                .runCount(entity.getRunCount())
                .lastGeneratedAt(entity.getLastGeneratedAt())
                .createdAt(entity.getCreatedAt())
                .build();
    }

    private String paramKey(ReportPlan.SqlParam param) {
        String name = normalize(param.getName());
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }

    private Map<String, String> databaseNames(Long userId) {
        Map<String, String> names = new HashMap<>();
        try {
            for (DataSourceDefinition definition : databaseRegistry.listForUser(userId)) {
                names.put(definition.getKey(), definition.getName());
            }
        } catch (RuntimeException e) {
            log.debug("读取数据源名称失败，将回退显示 key: {}", e.getMessage());
        }
        return names;
    }

    private ReportPlan parsePlan(String json) {
        try {
            ReportPlan plan = objectMapper.readValue(json, ReportPlan.class);
            if (plan == null) {
                throw new BadRequestException("收藏的报表计划为空");
            }
            return plan;
        } catch (JsonProcessingException e) {
            log.warn("解析收藏报表计划失败: {}", e.getMessage());
            throw new BadRequestException("收藏的报表计划已损坏，请删除后重新收藏");
        }
    }

    private ReportPlan parsePlanQuietly(String json) {
        try {
            return StringUtils.hasText(json) ? objectMapper.readValue(json, ReportPlan.class) : null;
        } catch (JsonProcessingException e) {
            log.warn("解析收藏报表计划失败（列表展示将省略参数）: {}", e.getMessage());
            return null;
        }
    }

    private String writePlan(ReportPlan plan) {
        try {
            return objectMapper.writeValueAsString(plan);
        } catch (JsonProcessingException e) {
            throw new BadRequestException("保存报表取数计划失败：" + safeMessage(e));
        }
    }

    /**
     * 解析收藏名称：用户可在创建时自定义；留空时使用默认名称。
     * 同一用户下的收藏名称必须唯一。
     */
    private String resolveBookmarkTitle(Long userId, String requestedTitle, String modelName,
                                        String templateName) {
        String provided = normalize(requestedTitle);
        String title;
        if (provided != null) {
            if (provided.length() > MAX_TITLE_LENGTH) {
                throw new BadRequestException("收藏名称不能超过 " + MAX_TITLE_LENGTH + " 个字符");
            }
            title = provided;
        } else {
            title = buildBookmarkTitle(modelName, templateName);
        }
        if (bookmarkMapper.countByUserAndTitle(userId, title) > 0) {
            throw new BadRequestException("该收藏已存在");
        }
        return title;
    }

    /**
     * 收藏名称默认按“模板名称 + _模型名称报表导出”生成，摘要单独展示。
     */
    private String buildBookmarkTitle(String modelName, String templateName) {
        String model = defaultValue(modelName, "未知模型");
        String template = defaultValue(templateName, "未命名模板");
        String suffix = "报表导出";
        String prefix = template + "_" + model;
        int maxPrefix = Math.max(1, MAX_TITLE_LENGTH - suffix.length());
        if (prefix.length() > maxPrefix) {
            prefix = prefix.substring(0, maxPrefix);
        }
        return prefix + suffix;
    }

    /**
     * 优先使用报表生成时记录的模型名称；旧数据没有记录时回退为“未知模型”。
     */
    private String resolveModelName(ReportFileEntity file) {
        String modelName = normalize(file.getModelName());
        return modelName == null ? "未知模型" : modelName;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max) + "...";
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String defaultValue(String value, String fallback) {
        String normalized = normalize(value);
        return normalized == null ? fallback : normalized;
    }

    private static String safeMessage(Throwable error) {
        String message = error == null ? null : error.getMessage();
        if (message == null || message.isBlank()) {
            return error == null ? "未知错误" : error.getClass().getSimpleName();
        }
        return message.length() > 300 ? message.substring(0, 300) + "..." : message;
    }

}

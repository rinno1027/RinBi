package org.rin.history;

import org.rin.config.AgentProperties;
import org.rin.db.DatabaseRegistry;
import org.rin.exception.BadRequestException;
import org.rin.exception.NotFoundException;
import org.rin.history.HistoryService.HistoryExchange;
import org.rin.history.dto.ConversationRolloverRequest;
import org.rin.history.dto.ConversationRolloverResult;
import org.rin.history.entity.ChatConversation;
import org.rin.model.ModelConfigService;
import org.rin.model.ModelContext;
import org.rin.model.ModelRuntime;
import org.rin.report.ReportTemplateStore;
import org.rin.report.dto.ReportTemplateInfo;
import org.rin.report.entity.ReportTemplateEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 会话续接：上下文达到模型上限比例后，把上一会话压缩成摘要并创建一个同类型的新会话。
 *
 * <p>数据问答：摘要 + 数据源 + 统计规则；智能报表：摘要 + 同一个 Excel 模板
 * （复制成新会话的独立模板记录）+ 数据源 + 统计规则。新会话 ID 全部重新生成。</p>
 */
@Service
public class ConversationRolloverService {

    private static final Logger log = LoggerFactory.getLogger(ConversationRolloverService.class);

    @Autowired
    private HistoryService historyService;

    @Autowired
    private ReportTemplateStore templateStore;

    @Autowired
    private org.rin.agent.LlmService llmService;

    @Autowired
    private ModelConfigService modelConfigService;

    @Autowired
    private DatabaseRegistry databaseRegistry;

    @Autowired
    private AgentProperties properties;

    public ConversationRolloverResult rollover(Long userId, ConversationRolloverRequest request) {
        if (request == null || !StringUtils.hasText(request.getConversationId())) {
            throw new BadRequestException("缺少当前会话 ID");
        }
        ChatConversation source = historyService.findConversation(userId, request.getConversationId());
        if (source == null) {
            throw new NotFoundException("当前会话不存在或不属于当前用户");
        }
        String feature = normalizeFeature(request.getFeatureType(), source.getFeatureType());
        if (StringUtils.hasText(source.getFeatureType())
                && !feature.equalsIgnoreCase(source.getFeatureType())) {
            throw new BadRequestException("功能类型与原会话不一致");
        }

        String database = normalize(request.getDatabase());
        if (database == null) {
            database = normalize(source.getDatasourceKey());
        }
        if (database != null && !databaseRegistry.getKeys(userId).contains(database)) {
            throw new BadRequestException("未授权的数据库: " + database);
        }
        List<Long> ruleIds = normalizeRuleIds(request.getRuleIds());
        if (database == null) {
            // 与数据问答/报表一致：未指定数据源时统计规则不生效。
            ruleIds = List.of();
        }

        String summary = buildSummary(userId, source, feature);
        String newConversationId = generateConversationId(feature);
        String title = "续接：" + defaultValue(source.getTitle(), "会话");
        historyService.createRolloverConversation(userId, newConversationId, feature,
                database, title, summary);

        ReportTemplateInfo template = null;
        if (HistoryService.FEATURE_REPORT.equals(feature)) {
            ReportTemplateEntity copied;
            try {
                copied = templateStore.copyToConversation(
                        userId, source.getConversationId(), newConversationId);
            } catch (RuntimeException e) {
                historyService.delete(userId, newConversationId);
                throw new BadRequestException("复制报表模板失败，请重新上传模板后重试");
            }
            if (copied == null) {
                historyService.delete(userId, newConversationId);
                throw new BadRequestException("当前报表会话没有可复用的模板，请重新上传模板");
            }
            template = toTemplateInfo(copied);
        }

        log.info("新建续接会话: userId={}, from={}, to={}, feature={}, database={}, rules={}",
                userId, source.getConversationId(), newConversationId, feature,
                database, ruleIds);
        return ConversationRolloverResult.builder()
                .conversationId(newConversationId)
                .featureType(feature)
                .title(title)
                .summary(summary)
                .database(database)
                .ruleIds(new ArrayList<>(ruleIds))
                .template(template)
                .inputChars(0L)
                .inputLimit(historyService.contextChars(userId, feature))
                .warnRatio(historyService.warnRatio())
                .build();
    }

    /**
     * 构造摘要源文本并调用模型压缩；模型不可用或失败时回退到本地摘要。
     */
    private String buildSummary(Long userId, ChatConversation source, String feature) {
        int sourceLimit = positive(properties.getContext().getSummarySourceChars(), 12000);
        int summaryLimit = positive(properties.getContext().getSummaryMaxChars(), 2000);
        List<HistoryExchange> exchanges = historyService.recentExchanges(
                userId, source.getConversationId(), 50);

        StringBuilder sourceText = new StringBuilder();
        sourceText.append("功能类型：").append(describeFeature(feature)).append('\n');
        sourceText.append("数据源：")
                .append(defaultValue(source.getDatasourceKey(), "未指定")).append('\n');
        if (StringUtils.hasText(source.getContextSummary())) {
            sourceText.append("更早会话摘要：")
                    .append(truncate(source.getContextSummary(),
                            Math.max(500, sourceLimit / 3)))
                    .append("\n\n");
        }
        if (HistoryService.FEATURE_REPORT.equals(feature)) {
            ReportTemplateEntity template = templateStore.findByConversation(
                    userId, source.getConversationId());
            if (template != null) {
                sourceText.append("报表模板：")
                        .append(defaultValue(template.getTemplateName(), "-")).append('\n');
                sourceText.append("模板结构：")
                        .append(defaultValue(template.getSheetSummary(), "-")).append("\n\n");
            }
        }

        int turn = 0;
        boolean any = false;
        for (HistoryExchange exchange : exchanges) {
            if (exchange == null || exchange.question() == null) {
                continue;
            }
            turn++;
            String block = "第" + turn + "轮\n用户：" + truncate(exchange.question(), 600)
                    + "\n助手：" + truncate(exchange.answer(), 900) + "\n\n";
            if (sourceText.length() + block.length() > sourceLimit) {
                break;
            }
            sourceText.append(block);
            any = true;
        }
        if (!any) {
            sourceText.append("（暂无问答记录）\n");
        }

        ModelRuntime runtime = resolveRuntime(userId);
        if (runtime != null) {
            ModelContext.bind(runtime);
            try {
                String summary = llmService.summarize(sourceText.toString(), summaryLimit);
                if (StringUtils.hasText(summary)) {
                    return summary.trim();
                }
            } catch (RuntimeException e) {
                log.warn("模型生成会话摘要失败，回退本地摘要: {}", e.getMessage());
            } finally {
                ModelContext.unbind();
            }
        }
        return fallbackSummary(source, feature, exchanges, summaryLimit);
    }

    private ModelRuntime resolveRuntime(Long userId) {
        ModelRuntime runtime = ModelContext.currentOrNull();
        if (runtime != null) {
            return runtime;
        }
        try {
            return modelConfigService.resolveForUser(userId);
        } catch (RuntimeException e) {
            log.debug("解析模型失败，使用本地摘要: {}", e.getMessage());
            return null;
        }
    }

    private String fallbackSummary(ChatConversation source, String feature,
                                   List<HistoryExchange> exchanges, int maxChars) {
        StringBuilder summary = new StringBuilder();
        summary.append("上一会话（").append(describeFeature(feature)).append("）共 ")
                .append(exchanges.size()).append(" 轮对话。");
        if (StringUtils.hasText(source.getDatasourceKey())) {
            summary.append("数据源：").append(source.getDatasourceKey()).append("。");
        }
        if (!exchanges.isEmpty()) {
            summary.append("用户关注：");
            int from = Math.max(0, exchanges.size() - 5);
            for (int i = from; i < exchanges.size(); i++) {
                if (i > from) {
                    summary.append("；");
                }
                summary.append(truncate(exchanges.get(i).question(), 80));
            }
            summary.append("。");
        }
        return truncate(summary.toString(), maxChars);
    }


    private static String describeFeature(String feature) {
        return HistoryService.FEATURE_REPORT.equals(feature) ? "智能报表" : "数据问答";
    }

    private static String normalizeFeature(String requested, String fallback) {
        String value = StringUtils.hasText(requested) ? requested.trim() : fallback;
        return StringUtils.hasText(value)
                && HistoryService.FEATURE_REPORT.equalsIgnoreCase(value.trim())
                ? HistoryService.FEATURE_REPORT : HistoryService.FEATURE_DATA_QA;
    }

    private static String normalize(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static List<Long> normalizeRuleIds(List<Long> ruleIds) {
        if (ruleIds == null || ruleIds.isEmpty()) {
            return List.of();
        }
        return ruleIds.stream().filter(Objects::nonNull).distinct().toList();
    }

    private static String generateConversationId(String feature) {
        String prefix = HistoryService.FEATURE_REPORT.equals(feature) ? "rep" : "conv";
        String id = prefix + "-" + UUID.randomUUID().toString().replace("-", "");
        return id.length() > 64 ? id.substring(0, 64) : id;
    }

    private ReportTemplateInfo toTemplateInfo(ReportTemplateEntity entity) {
        if (entity == null) {
            return null;
        }
        return ReportTemplateInfo.builder()
                .templateId(entity.getId())
                .conversationId(entity.getConversationId())
                .templateName(entity.getTemplateName())
                .downloadUrl("/api/report/templates/" + entity.getId())
                .fileSize(entity.getFileSize())
                .contentType(entity.getContentType())
                .sheetSummary(entity.getSheetSummary())
                .createdAt(entity.getCreatedAt())
                .build();
    }

    private static String defaultValue(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private static String truncate(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        if (maxChars <= 0 || trimmed.length() <= maxChars) {
            return trimmed;
        }
        return trimmed.substring(0, maxChars) + "...";
    }

    private static int positive(Integer value, int fallback) {
        return value == null || value <= 0 ? fallback : value;
    }
}


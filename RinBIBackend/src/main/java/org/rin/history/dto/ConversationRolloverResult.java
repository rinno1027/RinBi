package org.rin.history.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.rin.report.dto.ReportTemplateInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * 新建续接会话的结果：新会话 ID、摘要、数据源/规则选择，以及报表模板。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConversationRolloverResult {

    private String conversationId;

    /**
     * DATA_QA / REPORT。
     */
    private String featureType;

    private String title;

    /**
     * 上一会话的压缩摘要，已写入新会话的 context_summary。
     */
    private String summary;

    /**
     * 新会话继续使用的数据源 key。
     */
    private String database;

    /**
     * 新会话继续使用的统计规则 ID。
     */
    @Builder.Default
    private List<Long> ruleIds = new ArrayList<>();

    /**
     * 报表会话复制过来的模板；数据问答为 null。
     */
    private ReportTemplateInfo template;

    @Builder.Default
    private Long inputChars = 0L;

    private Integer inputLimit;

    private Double warnRatio;
}

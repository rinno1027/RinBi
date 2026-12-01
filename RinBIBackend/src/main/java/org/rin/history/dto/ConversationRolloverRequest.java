package org.rin.history.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 新建「续接会话」请求：把当前会话摘要压缩后带入一个全新的同类型会话。
 *
 * <p>数据问答与智能报表共用该接口；报表会话会同时复制同一个 Excel 模板。</p>
 */
@Data
public class ConversationRolloverRequest {

    /**
     * 当前（即将达到上限的）会话 ID。
     */
    private String conversationId;

    /**
     * 功能类型：DATA_QA / REPORT；为空时沿用原会话类型。
     */
    private String featureType;

    /**
     * 新会话继续使用的数据源 key。
     */
    private String database;

    /**
     * 新会话继续使用的统计规则 ID。
     */
    private List<Long> ruleIds = new ArrayList<>();
}

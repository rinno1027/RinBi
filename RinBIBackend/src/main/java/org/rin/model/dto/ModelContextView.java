package org.rin.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 当前用户所选模型对指定功能的上下文输入上限。
 *
 * <p>切换模型后前端调用该接口刷新「字符数上限」；上限已按
 * 「模型 context_window_chars → 报表专属回退 → 全局回退」解析完毕。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ModelContextView {

    private Long modelId;

    private String modelKey;

    private String name;

    /**
     * 模型自身配置的上下文输入上限；未配置时为 null。
     */
    private Integer contextWindowChars;

    /**
     * 实际生效的会话输入字符上限（已包含全局回退）。
     */
    private Integer inputLimit;

    /**
     * 达到该比例时前端提示新建会话。
     */
    private Double warnRatio;

    /**
     * DATA_QA / REPORT。
     */
    private String featureType;
}

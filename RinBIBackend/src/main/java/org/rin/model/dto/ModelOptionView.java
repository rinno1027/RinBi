package org.rin.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.rin.model.entity.LlmModelConfig;

/**
 * 普通用户可见的模型选项。
 *
 * <p>只暴露展示所需字段，绝不返回服务地址、API Key 等敏感配置。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ModelOptionView {

    private Long id;

    private String modelKey;

    private String name;

    private String provider;

    private String modelName;

    /**
     * 是否为全局默认模型。
     */
    private Boolean defaultModel;

    /**
     * 是否为当前用户正在使用的模型。
     */
    private Boolean selected;

    public static ModelOptionView from(LlmModelConfig row, boolean selected) {
        return ModelOptionView.builder()
                .id(row.getId())
                .modelKey(row.getModelKey())
                .name(row.getName())
                .provider(row.getProvider())
                .modelName(row.getModelName())
                .defaultModel(Boolean.TRUE.equals(row.getDefaultModel()))
                .selected(selected)
                .build();
    }
}

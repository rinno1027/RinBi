package org.rin.model.dto;

import lombok.Data;

/**
 * 用户切换默认模型的请求体；{@code modelId} 为空表示跟随全局默认模型。
 */
@Data
public class ModelPreferenceRequest {

    private Long modelId;
}

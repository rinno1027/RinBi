package org.rin.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.rin.model.entity.LlmModelConfig;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 管理员模型配置视图。
 *
 * <p>只返回「是否已保存 API Key」，不返回密钥明文或密文。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminModelView {

    private Long id;

    private String modelKey;

    private String name;

    private String provider;

    private String baseUrl;

    private String modelName;

    private String reasoningModelName;

    private boolean apiKeyConfigured;

    private Double temperature;

    private Double topP;

    private Integer maxTokens;

    private Integer contextWindowChars;

    private Integer timeoutSeconds;

    private Integer maxConnections;

    private Integer maxConnectionsPerRoute;

    private Integer connectionRequestTimeoutSeconds;

    private Integer idleTimeoutSeconds;

    private Integer connectionTtlSeconds;

    private Integer connectTimeoutSeconds;

    private String reasoningEffort;

    private String thinkingType;

    private Boolean returnThinking;

    private Boolean logRequests;

    private Boolean logResponses;

    private Boolean defaultModel;

    private Boolean enabled;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public static AdminModelView from(LlmModelConfig row) {
        return AdminModelView.builder()
                .id(row.getId())
                .modelKey(row.getModelKey())
                .name(row.getName())
                .provider(row.getProvider())
                .baseUrl(row.getBaseUrl())
                .modelName(row.getModelName())
                .reasoningModelName(row.getReasoningModelName())
                .apiKeyConfigured(StringUtils.hasText(row.getApiKey()))
                .temperature(row.getTemperature())
                .topP(row.getTopP())
                .maxTokens(row.getMaxTokens())
                .contextWindowChars(row.getContextWindowChars())
                .timeoutSeconds(row.getTimeoutSeconds())
                .maxConnections(row.getMaxConnections())
                .maxConnectionsPerRoute(row.getMaxConnectionsPerRoute())
                .connectionRequestTimeoutSeconds(row.getConnectionRequestTimeoutSeconds())
                .idleTimeoutSeconds(row.getIdleTimeoutSeconds())
                .connectionTtlSeconds(row.getConnectionTtlSeconds())
                .connectTimeoutSeconds(row.getConnectTimeoutSeconds())
                .reasoningEffort(row.getReasoningEffort())
                .thinkingType(row.getThinkingType())
                .returnThinking(row.getReturnThinking())
                .logRequests(row.getLogRequests())
                .logResponses(row.getLogResponses())
                .defaultModel(row.getDefaultModel())
                .enabled(row.getEnabled())
                .createdAt(row.getCreatedAt())
                .updatedAt(row.getUpdatedAt())
                .build();
    }
}

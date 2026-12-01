package org.rin.model.dto;

import lombok.Data;

/**
 * 管理员新增/修改模型配置的请求体。
 *
 * <p>{@code apiKey} 留空表示保留原有密钥；只在需要更换时才重新填写。</p>
 */
@Data
public class ModelConfigRequest {

    /**
     * 模型标识，全局唯一，仅支持字母、数字、下划线与短横线。
     */
    private String modelKey;

    private String name;

    /**
     * openai-compatible（默认）/ ollama。
     */
    private String provider;

    private String baseUrl;

    private String modelName;

    private String reasoningModelName;

    private String apiKey;

    private Double temperature;

    /**
     * nucleus 采样 top_p（0.01-1.0）；留空表示不下发该字段。
     */
    private Double topP;

    private Integer maxTokens;

    /**
     * 模型上下文输入上限（字符）；留空回退到全局配置。
     */
    private Integer contextWindowChars;

    private Integer timeoutSeconds;

    /**
     * Apache HttpClient 连接池最大连接数；留空使用默认值。
     */
    private Integer maxConnections;

    /**
     * 单路由最大连接数；留空使用默认值。
     */
    private Integer maxConnectionsPerRoute;

    /**
     * 从连接池获取连接的等待时间（秒）；留空使用默认值。
     */
    private Integer connectionRequestTimeoutSeconds;

    /**
     * 空闲连接回收时间（秒）；留空使用默认值。
     */
    private Integer idleTimeoutSeconds;

    /**
     * 连接存活时间（秒）；留空使用默认值。
     */
    private Integer connectionTtlSeconds;

    /**
     * 建立 TCP 连接超时时间（秒）；留空使用默认值。
     */
    private Integer connectTimeoutSeconds;

    private String reasoningEffort;

    private String thinkingType;

    private Boolean returnThinking;

    private Boolean logRequests;

    private Boolean logResponses;

    /**
     * 设为全局默认模型；同一时间只保留一个。
     */
    private Boolean defaultModel;

    private Boolean enabled;
}

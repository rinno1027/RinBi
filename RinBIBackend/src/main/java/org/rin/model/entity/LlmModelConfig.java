package org.rin.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 大模型配置，对应元数据库 rinbidb.llm_model。
 *
 * <p>模型地址、模型名与 API Key 全部由管理员在「管理控制台 → 模型配置」中维护，
 * 不再写入 application*.yml；业务侧每次请求按用户偏好从本表解析。</p>
 */
@Data
@TableName("llm_model")
public class LlmModelConfig {

    /**
     * OpenAI 兼容协议（DeepSeek / Qwen / OpenAI 等）。
     */
    public static final String PROVIDER_OPENAI = "openai-compatible";

    /**
     * 本地 Ollama 协议。
     */
    public static final String PROVIDER_OLLAMA = "ollama";

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 模型标识，全局唯一，用于日志与运维定位。
     */
    private String modelKey;

    /**
     * 显示名称，前端模型下拉框展示。
     */
    private String name;

    /**
     * 协议类型：openai-compatible / ollama。
     */
    private String provider;

    /**
     * 服务根地址，例如 https://api.deepseek.com 或 http://localhost:11434。
     */
    private String baseUrl;

    /**
     * 普通对话模型名。
     */
    private String modelName;

    /**
     * 结果整理阶段使用的推理模型名；留空时回退到 modelName。
     */
    private String reasoningModelName;

    /**
     * AES-GCM 加密后的 API Key；Ollama 等本地服务可以为空。
     */
    @ToString.Exclude
    private String apiKey;

    /**
     * 采样温度；留空交由服务端默认。
     */
    private Double temperature;

    /**
     * nucleus 采样 top_p（0.01-1.0）；留空表示不下发该字段，
     * 便于兼容只接受默认值的推理模型。
     */
    private Double topP;

    private Integer maxTokens;

    /**
     * 模型上下文输入上限（字符）；用于会话累计输入预算与新建会话提示。
     * 留空时回退到 agent.context.max-conversation-chars。
     */
    private Integer contextWindowChars;

    private Integer timeoutSeconds;

    /**
     * Apache HttpClient 连接池最大连接数；留空使用默认值。
     */
    private Integer maxConnections;

    /**
     * 单个路由（同一服务地址）的最大连接数；留空使用默认值。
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

    /**
     * 推理强度（如 low / high / max），留空则不下发。
     */
    private String reasoningEffort;

    /**
     * 思考模式开关（enabled / disabled）。
     * OpenAI 兼容服务写入请求体 thinking.type；Ollama 映射为请求体 think。
     * 留空则不下发，使用模型自身的默认思考行为。
     */
    private String thinkingType;

    private Boolean returnThinking;

    private Boolean logRequests;

    private Boolean logResponses;

    /**
     * 全局默认模型；同一时间只保留一个，应用启动或用户未选择时使用。
     */
    private Boolean defaultModel;

    private Boolean enabled;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

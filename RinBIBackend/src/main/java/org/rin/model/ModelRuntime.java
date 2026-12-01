package org.rin.model;

import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.ollama.OllamaStreamingChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import org.rin.config.AgentProperties;
import org.rin.config.OllamaThinkingOptions;
import org.rin.config.OpenAiChatModelOptions;
import org.rin.config.http.ApacheHttpClientBuilder;
import org.rin.model.entity.LlmModelConfig;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 一次模型调用的运行时快照。
 *
 * <p>由 {@link LlmModelConfig} 构造，持有解密后的 API Key 与解析后的默认值；
 * {@link StreamingChatModel} 按需延迟创建并缓存，避免每次请求都重建 HTTP 客户端。</p>
 *
 * <p>HTTP 请求统一走 Apache HttpClient 连接池，连接池参数来自模型配置；
 * 配置更新时由 {@code ModelConfigService} 调用 {@link #close()} 释放旧连接池。</p>
 */
public final class ModelRuntime implements AutoCloseable {

    private static final int DEFAULT_TIMEOUT_SECONDS = 300;
    private static final int OLLAMA_NUM_CTX = 8000;
    private static final int DEFAULT_MAX_CONNECTIONS = 50;
    private static final int DEFAULT_MAX_CONNECTIONS_PER_ROUTE = 10;
    private static final int DEFAULT_CONNECTION_REQUEST_TIMEOUT_SECONDS = 30;
    private static final int DEFAULT_IDLE_TIMEOUT_SECONDS = 60;
    private static final int DEFAULT_CONNECTION_TTL_SECONDS = 300;
    private static final int DEFAULT_CONNECT_TIMEOUT_SECONDS = 30;

    private final Long modelId;
    private final String modelKey;
    private final String displayName;
    private final String provider;
    private final String baseUrl;
    private final String modelName;
    private final String reasoningModelName;
    private final String apiKey;
    private final Double temperature;
    private final Double topP;
    private final Integer maxTokens;
    private final Integer contextWindowChars;
    private final int timeoutSeconds;
    private final String reasoningEffort;
    private final String thinkingType;
    private final boolean returnThinking;
    private final boolean logRequests;
    private final boolean logResponses;
    private final long updatedAtMillis;
    private final ApacheHttpClientBuilder httpClientBuilder;

    private volatile StreamingChatModel chatModel;
    private volatile StreamingChatModel reasoningChatModel;

    private ModelRuntime(LlmModelConfig row, String decryptedApiKey) {
        this.modelId = row.getId();
        this.modelKey = row.getModelKey();
        this.displayName = StringUtils.hasText(row.getName())
                ? row.getName().trim() : row.getModelKey();
        this.provider = LlmModelConfig.PROVIDER_OLLAMA.equalsIgnoreCase(row.getProvider())
                ? LlmModelConfig.PROVIDER_OLLAMA : LlmModelConfig.PROVIDER_OPENAI;
        this.baseUrl = row.getBaseUrl() == null ? null : row.getBaseUrl().trim();
        this.modelName = row.getModelName() == null ? null : row.getModelName().trim();
        this.reasoningModelName = trimToNull(row.getReasoningModelName());
        this.apiKey = trimToNull(decryptedApiKey);
        this.temperature = row.getTemperature();
        this.topP = row.getTopP();
        this.maxTokens = row.getMaxTokens();
        this.contextWindowChars = row.getContextWindowChars();
        this.timeoutSeconds = positive(row.getTimeoutSeconds(), DEFAULT_TIMEOUT_SECONDS);
        this.reasoningEffort = trimToNull(row.getReasoningEffort());
        this.thinkingType = trimToNull(row.getThinkingType());
        this.returnThinking = row.getReturnThinking() == null
                || Boolean.TRUE.equals(row.getReturnThinking());
        this.logRequests = Boolean.TRUE.equals(row.getLogRequests());
        this.logResponses = Boolean.TRUE.equals(row.getLogResponses());
        this.updatedAtMillis = toEpochMillis(row.getUpdatedAt());
        // 每个模型独享一个 Apache 连接池；对话模型与推理模型复用同一个客户端。
        this.httpClientBuilder = new ApacheHttpClientBuilder()
                .maxConnections(positive(row.getMaxConnections(), DEFAULT_MAX_CONNECTIONS))
                .maxConnectionsPerRoute(positive(row.getMaxConnectionsPerRoute(),
                        DEFAULT_MAX_CONNECTIONS_PER_ROUTE))
                .connectionRequestTimeout(Duration.ofSeconds(positive(
                        row.getConnectionRequestTimeoutSeconds(),
                        DEFAULT_CONNECTION_REQUEST_TIMEOUT_SECONDS)))
                .idleTimeout(Duration.ofSeconds(positive(row.getIdleTimeoutSeconds(),
                        DEFAULT_IDLE_TIMEOUT_SECONDS)))
                .connectionTtl(Duration.ofSeconds(positive(row.getConnectionTtlSeconds(),
                        DEFAULT_CONNECTION_TTL_SECONDS)))
                .connectTimeout(Duration.ofSeconds(positive(row.getConnectTimeoutSeconds(),
                        DEFAULT_CONNECT_TIMEOUT_SECONDS)))
                .readTimeout(Duration.ofSeconds(timeoutSeconds));
    }

    public static ModelRuntime from(LlmModelConfig row, String decryptedApiKey) {
        return row == null ? null : new ModelRuntime(row, decryptedApiKey);
    }

    /**
     * 普通对话模型（生成查询计划、报表取数计划）。
     */
    public StreamingChatModel chatModel() {
        StreamingChatModel model = chatModel;
        if (model == null) {
            synchronized (this) {
                model = chatModel;
                if (model == null) {
                    model = build(false);
                    chatModel = model;
                }
            }
        }
        return model;
    }

    /**
     * 结果整理模型：优先使用推理模型名，并强制解析思考内容。
     */
    public StreamingChatModel reasoningModel() {
        StreamingChatModel model = reasoningChatModel;
        if (model == null) {
            synchronized (this) {
                model = reasoningChatModel;
                if (model == null) {
                    model = build(true);
                    reasoningChatModel = model;
                }
            }
        }
        return model;
    }

    private StreamingChatModel build(boolean reasoning) {
        String targetModel = reasoning
                ? firstNonBlank(reasoningModelName, modelName)
                : firstNonBlank(modelName, reasoningModelName);
        if (!StringUtils.hasText(baseUrl)) {
            throw new IllegalStateException(
                    "模型「" + displayName + "」缺少服务地址，请管理员在模型配置中补全");
        }
        if (!StringUtils.hasText(targetModel)) {
            throw new IllegalStateException(
                    "模型「" + displayName + "」缺少模型名，请管理员在模型配置中补全");
        }
        if (LlmModelConfig.PROVIDER_OLLAMA.equals(provider)) {
            OllamaStreamingChatModel.OllamaStreamingChatModelBuilder builder =
                    OllamaStreamingChatModel.builder()
                            .baseUrl(baseUrl)
                            .modelName(targetModel)
                            .logRequests(logRequests)
                            .logResponses(logResponses)
                            .numCtx(OLLAMA_NUM_CTX)
                            .temperature(temperature)
                            .timeout(Duration.ofSeconds(timeoutSeconds))
                            .returnThinking(reasoning || returnThinking)
                            .httpClientBuilder(httpClientBuilder);
            if (topP != null) {
                builder.topP(topP);
            }
            // Ollama 的思考开关是请求体里的 think；thinkingType 决定是否下发，
            // 未配置时交给模型自身默认行为（支持 thinking 的模型默认开启）。
            Boolean think = OllamaThinkingOptions.resolve(baseUrl, targetModel, thinkingType);
            if (think != null) {
                builder.think(think);
            }
            return builder.build();
        }

        OpenAiStreamingChatModel.OpenAiStreamingChatModelBuilder builder =
                OpenAiStreamingChatModel.builder()
                        .baseUrl(baseUrl)
                        .modelName(targetModel)
                        .apiKey(apiKey)
                        .logRequests(logRequests)
                        .logResponses(logResponses)
                        .maxTokens(maxTokens)
                        .temperature(temperature)
                        .timeout(Duration.ofSeconds(timeoutSeconds))
                        .returnThinking(reasoning || returnThinking)
                        .httpClientBuilder(httpClientBuilder);
        // top_p 只有配置后才下发，避免推理模型因不支持的参数被拒绝
        if (topP != null) {
            builder.topP(topP);
        }
        // reasoning_effort / thinking.type 只有配置后才写入请求体
        OpenAiChatModelOptions.applyReasoningOptions(builder, reasoningOptions());
        return builder.build();
    }

    private AgentProperties.Llm reasoningOptions() {
        AgentProperties.Llm options = new AgentProperties.Llm();
        options.setReasoningEffort(reasoningEffort);
        options.setThinkingType(thinkingType);
        return options;
    }

    private static long toEpochMillis(LocalDateTime value) {
        return value == null ? 0L : value.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (StringUtils.hasText(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static int positive(Integer value, int fallback) {
        return value == null || value <= 0 ? fallback : value;
    }

    /**
     * 关闭底层 Apache 连接池：配置更新、模型删除或运行时被替换时调用，
     * 避免延迟加载产生的旧连接池长期占用资源。
     */
    @Override
    public void close() {
        httpClientBuilder.close();
    }

    public Long getModelId() {
        return modelId;
    }

    public String getModelKey() {
        return modelKey;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getProvider() {
        return provider;
    }

    public String getModelName() {
        return modelName;
    }

    public Integer getContextWindowChars() {
        return contextWindowChars;
    }

    public Double getTopP() {
        return topP;
    }

    public int timeoutSeconds() {
        return timeoutSeconds;
    }

    public long updatedAtMillis() {
        return updatedAtMillis;
    }
}

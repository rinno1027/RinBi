package org.rin.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * 把「思考模式」配置映射为 Ollama 原生请求体的 {@code think} 字段。
 *
 * <p>LangChain4j 的 {@code returnThinking} 只负责解析响应里的 thinking 内容，不会下发
 * 请求参数；Ollama 的思考开关是请求体中的 {@code think}。二者必须分别配置，否则会出现
 * “响应解析已开启但模型根本没有思考”的情况。</p>
 *
 * <p>注意：Ollama 对不支持 thinking 的模型（如 qwen2.5）下发 {@code think:true} 会直接
 * 返回 400。因此只有确认模型 capabilities 含 thinking 时才下发 true；disabled 则始终
 * 下发 false，避免误开启。</p>
 */
public final class OllamaThinkingOptions {

    private static final Logger log = LoggerFactory.getLogger(OllamaThinkingOptions.class);
    private static final Pattern THINKING_CAPABILITY =
            Pattern.compile("\"capabilities\"\\s*:\\s*\\[[^\\]]*\"thinking\"");
    private static final Duration SHOW_TIMEOUT = Duration.ofSeconds(3);

    private OllamaThinkingOptions() {
    }

    /**
     * @return {@code true}=开启思考、{@code false}=关闭思考、{@code null}=不下发（模型默认）
     */
    public static Boolean resolve(String baseUrl, String modelName, String thinkingType) {
        if (thinkingType == null || thinkingType.isBlank()) {
            return null;
        }
        String mode = thinkingType.trim().toLowerCase();
        if ("disabled".equals(mode) || "false".equals(mode) || "off".equals(mode)) {
            return Boolean.FALSE;
        }
        if (!"enabled".equals(mode) && !"true".equals(mode) && !"on".equals(mode)) {
            return null;
        }
        if (!supportsThinking(baseUrl, modelName)) {
            log.warn("Ollama 模型 {} 不支持思考模式，已忽略 thinking-type=enabled", modelName);
            return null;
        }
        return Boolean.TRUE;
    }

    /**
     * 通过 Ollama 的 {@code /api/show} 判断模型 capabilities 是否包含 thinking。
     * 查询失败时按“不支持”处理，避免向模型下发无法识别的参数。
     */
    private static boolean supportsThinking(String baseUrl, String modelName) {
        if (baseUrl == null || baseUrl.isBlank() || modelName == null || modelName.isBlank()) {
            return false;
        }
        String root = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        try {
            String body = "{\"model\":\""
                    + modelName.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
            HttpRequest request = HttpRequest.newBuilder(URI.create(root + "/api/show"))
                    .timeout(SHOW_TIMEOUT)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                return false;
            }
            return THINKING_CAPABILITY.matcher(response.body()).find();
        } catch (Exception e) {
            log.debug("查询 Ollama 模型思考能力失败: model={}, error={}", modelName, e.toString());
            return false;
        }
    }
}

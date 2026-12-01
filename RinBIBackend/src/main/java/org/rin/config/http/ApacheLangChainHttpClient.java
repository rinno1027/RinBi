package org.rin.config.http;

import dev.langchain4j.exception.HttpException;
import dev.langchain4j.http.client.FormDataFile;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.http.client.sse.ServerSentEventListener;
import dev.langchain4j.http.client.sse.ServerSentEventParser;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.entity.mime.MultipartEntityBuilder;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 把 Apache HttpClient 5 适配为 LangChain4j 的 {@link HttpClient}。
 *
 * <p>LangChain4j 只内置 JDK HttpClient，本项目需要在每个模型上独立配置连接池，
 * 因此通过该适配器把请求转交给 Apache 的 {@link CloseableHttpClient}。
 * 流式响应（SSE）在后台线程执行，解析器仍使用 LangChain4j 提供的
 * {@link ServerSentEventParser}，对外行为与 JDK 实现保持一致。</p>
 */
public final class ApacheLangChainHttpClient implements HttpClient, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ApacheLangChainHttpClient.class);

    /**
     * 流式读取是阻塞 IO，用后台线程执行，避免占用调用方线程；
     * 线程为守护线程，空闲后会自然回收。
     */
    private static final ExecutorService STREAM_EXECUTOR = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "langchain4j-apache-stream");
        thread.setDaemon(true);
        return thread;
    });

    private final CloseableHttpClient delegate;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public ApacheLangChainHttpClient(CloseableHttpClient delegate) {
        this.delegate = delegate;
    }

    @Override
    public SuccessfulHttpResponse execute(HttpRequest request) throws HttpException {
        try {
            return delegate.execute(toApacheRequest(request), response -> {
                int status = response.getCode();
                byte[] body = response.getEntity() == null
                        ? new byte[0] : EntityUtils.toByteArray(response.getEntity());
                if (status < 200 || status >= 300) {
                    throw toHttpException(status, body);
                }
                return SuccessfulHttpResponse.builder()
                        .statusCode(status)
                        .headers(toHeaders(response.getHeaders()))
                        .body(body)
                        .build();
            });
        } catch (HttpException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Apache HttpClient 请求失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void execute(HttpRequest request, ServerSentEventParser parser,
                        ServerSentEventListener listener) {
        STREAM_EXECUTOR.submit(() -> {
            try {
                delegate.execute(toApacheRequest(request), response -> {
                    int status = response.getCode();
                    Map<String, List<String>> headers = toHeaders(response.getHeaders());
                    if (status < 200 || status >= 300) {
                        byte[] body = response.getEntity() == null
                                ? new byte[0] : EntityUtils.toByteArray(response.getEntity());
                        listener.onError(toHttpException(status, body));
                        return null;
                    }
                    listener.onOpen(SuccessfulHttpResponse.builder()
                            .statusCode(status)
                            .headers(headers)
                            .body(new byte[0])
                            .build());
                    if (response.getEntity() != null) {
                        // parse 内部会持续读取直到流结束，取消时由解析句柄关闭输入流。
                        parser.parse(response.getEntity().getContent(), listener);
                    }
                    // LangChain4j 的监听器依赖 onClose 触发流结束回调（OpenAI 客户端用它在
                    // [DONE] 之后完成响应），必须在解析正常结束后显式通知。
                    listener.onClose();
                    return null;
                });
            } catch (Throwable e) {
                if (!closed.get()) {
                    log.debug("Apache HttpClient 流式请求失败: {}", e.toString());
                    listener.onError(e);
                }
            }
        });
    }

    private HttpUriRequestBase toApacheRequest(HttpRequest request) {
        HttpUriRequestBase apache = new HttpUriRequestBase(
                request.method().name(), URI.create(request.url()));
        request.headers().forEach((name, values) -> {
            if (values != null) {
                values.forEach(value -> apache.addHeader(name, value));
            }
        });
        if (request.body() != null) {
            // LangChain4j 的 body 均为 JSON；若调用方已设置 Content-Type，Apache 会保留原值。
            apache.setEntity(new ByteArrayEntity(
                    request.body().getBytes(StandardCharsets.UTF_8), ContentType.APPLICATION_JSON));
        } else if (!request.formDataFields().isEmpty() || !request.formDataFiles().isEmpty()) {
            MultipartEntityBuilder builder = MultipartEntityBuilder.create();
            request.formDataFields().forEach((name, value) ->
                    builder.addTextBody(name, value, ContentType.TEXT_PLAIN));
            request.formDataFiles().forEach((name, file) ->
                    builder.addBinaryBody(name, file.content(),
                            contentType(file), file.fileName()));
            apache.setEntity(builder.build());
        }
        return apache;
    }

    private static ContentType contentType(FormDataFile file) {
        if (file.contentType() == null || file.contentType().isBlank()) {
            return ContentType.APPLICATION_OCTET_STREAM;
        }
        try {
            return ContentType.parse(file.contentType());
        } catch (RuntimeException e) {
            return ContentType.APPLICATION_OCTET_STREAM;
        }
    }

    private static Map<String, List<String>> toHeaders(Header[] headers) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (headers != null) {
            for (Header header : headers) {
                result.computeIfAbsent(header.getName(), key -> new ArrayList<>())
                        .add(header.getValue());
            }
        }
        return result;
    }

    private static HttpException toHttpException(int status, byte[] body) {
        return new HttpException(status, new String(body, StandardCharsets.UTF_8));
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            try {
                delegate.close();
            } catch (Exception e) {
                log.debug("关闭 Apache HttpClient 失败: {}", e.toString());
            }
        }
    }
}

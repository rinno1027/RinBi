package org.rin.config.http;

import dev.langchain4j.http.client.HttpClientBuilder;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;

/**
 * LangChain4j {@link HttpClientBuilder} 的 Apache HttpClient 5 实现。
 *
 * <p>每个模型配置持有独立实例，可单独设置连接池大小、获取连接超时、
 * 空闲连接回收与连接存活时间，避免不同模型互相抢占连接。</p>
 *
 * <p>{@link #build()} 会缓存首次创建的客户端，使同一模型的对话模型与
 * 推理模型复用同一个连接池；配置更新时由 {@code ModelRuntime#close()}
 * 关闭旧连接池，防止延迟加载过程中产生泄漏。</p>
 */
public final class ApacheHttpClientBuilder implements HttpClientBuilder {

    private static final Logger log = LoggerFactory.getLogger(ApacheHttpClientBuilder.class);

    private static final int DEFAULT_MAX_CONNECTIONS = 50;
    private static final int DEFAULT_MAX_CONNECTIONS_PER_ROUTE = 10;
    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(300);
    private static final Duration DEFAULT_CONNECTION_REQUEST_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration DEFAULT_CONNECTION_TTL = Duration.ofMinutes(5);

    private Duration connectTimeout = DEFAULT_CONNECT_TIMEOUT;
    private Duration readTimeout = DEFAULT_READ_TIMEOUT;
    private int maxConnections = DEFAULT_MAX_CONNECTIONS;
    private int maxConnectionsPerRoute = DEFAULT_MAX_CONNECTIONS_PER_ROUTE;
    private Duration connectionRequestTimeout = DEFAULT_CONNECTION_REQUEST_TIMEOUT;
    private Duration idleTimeout = DEFAULT_IDLE_TIMEOUT;
    private Duration connectionTtl = DEFAULT_CONNECTION_TTL;

    private volatile ApacheLangChainHttpClient client;

    @Override
    public Duration connectTimeout() {
        return connectTimeout;
    }

    @Override
    public ApacheHttpClientBuilder connectTimeout(Duration connectTimeout) {
        this.connectTimeout = positive(connectTimeout, DEFAULT_CONNECT_TIMEOUT);
        return this;
    }

    @Override
    public Duration readTimeout() {
        return readTimeout;
    }

    @Override
    public ApacheHttpClientBuilder readTimeout(Duration readTimeout) {
        this.readTimeout = positive(readTimeout, DEFAULT_READ_TIMEOUT);
        return this;
    }

    public ApacheHttpClientBuilder maxConnections(int maxConnections) {
        this.maxConnections = maxConnections <= 0 ? DEFAULT_MAX_CONNECTIONS : maxConnections;
        return this;
    }

    public ApacheHttpClientBuilder maxConnectionsPerRoute(int maxConnectionsPerRoute) {
        this.maxConnectionsPerRoute = maxConnectionsPerRoute <= 0
                ? DEFAULT_MAX_CONNECTIONS_PER_ROUTE : maxConnectionsPerRoute;
        return this;
    }

    public ApacheHttpClientBuilder connectionRequestTimeout(Duration timeout) {
        this.connectionRequestTimeout = positive(timeout, DEFAULT_CONNECTION_REQUEST_TIMEOUT);
        return this;
    }

    public ApacheHttpClientBuilder idleTimeout(Duration idleTimeout) {
        this.idleTimeout = positive(idleTimeout, DEFAULT_IDLE_TIMEOUT);
        return this;
    }

    public ApacheHttpClientBuilder connectionTtl(Duration connectionTtl) {
        this.connectionTtl = positive(connectionTtl, DEFAULT_CONNECTION_TTL);
        return this;
    }

    @Override
    public ApacheLangChainHttpClient build() {
        ApacheLangChainHttpClient current = client;
        if (current == null) {
            synchronized (this) {
                current = client;
                if (current == null) {
                    current = createClient();
                    client = current;
                }
            }
        }
        return current;
    }

    private ApacheLangChainHttpClient createClient() {
        ConnectionConfig connectionConfig = ConnectionConfig.custom()
                .setConnectTimeout(Timeout.ofMilliseconds(connectTimeout.toMillis()))
                .setSocketTimeout(Timeout.ofMilliseconds(readTimeout.toMillis()))
                .setTimeToLive(TimeValue.ofMilliseconds(connectionTtl.toMillis()))
                .build();
        PoolingHttpClientConnectionManager connectionManager =
                PoolingHttpClientConnectionManagerBuilder.create()
                        .setMaxConnTotal(maxConnections)
                        .setMaxConnPerRoute(maxConnectionsPerRoute)
                        .setDefaultConnectionConfig(connectionConfig)
                        .build();
        RequestConfig requestConfig = RequestConfig.custom()
                .setConnectionRequestTimeout(Timeout.ofMilliseconds(
                        connectionRequestTimeout.toMillis()))
                .setResponseTimeout(Timeout.ofMilliseconds(readTimeout.toMillis()))
                .build();
        CloseableHttpClient httpClient = HttpClients.custom()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(requestConfig)
                .evictExpiredConnections()
                .evictIdleConnections(TimeValue.ofMilliseconds(idleTimeout.toMillis()))
                .disableAutomaticRetries()
                .build();
        log.debug("创建 Apache HttpClient: maxConnections={}, maxPerRoute={}, connectTimeout={}ms,"
                        + " readTimeout={}ms, acquireTimeout={}ms, idleTimeout={}ms, ttl={}ms",
                maxConnections, maxConnectionsPerRoute, connectTimeout.toMillis(),
                readTimeout.toMillis(), connectionRequestTimeout.toMillis(),
                idleTimeout.toMillis(), connectionTtl.toMillis());
        return new ApacheLangChainHttpClient(httpClient);
    }

    /**
     * 关闭当前连接池；下次 {@link #build()} 会重新创建。
     */
    public void close() {
        ApacheLangChainHttpClient current;
        synchronized (this) {
            current = client;
            client = null;
        }
        if (current != null) {
            current.close();
        }
    }

    private static Duration positive(Duration value, Duration fallback) {
        return value == null || value.isNegative() || value.isZero() ? fallback : value;
    }
}

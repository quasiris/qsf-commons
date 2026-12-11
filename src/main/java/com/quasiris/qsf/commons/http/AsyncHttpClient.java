package com.quasiris.qsf.commons.http;

import com.quasiris.qsf.commons.util.JsonUtil;
import jakarta.annotation.Nullable;
import org.apache.hc.client5.http.async.methods.SimpleHttpRequest;
import org.apache.hc.client5.http.async.methods.SimpleHttpResponse;
import org.apache.hc.client5.http.async.methods.SimpleRequestBuilder;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy;
import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.apache.hc.client5.http.impl.async.HttpAsyncClients;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManager;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManagerBuilder;
import org.apache.hc.core5.concurrent.FutureCallback;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.RequestNotExecutedException;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.http2.HttpVersionPolicy;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.reactor.IOReactorStatus;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

/**
 * Fire-and-forget async HTTP client.
 * <p>
 * By default all instances share one pooled {@link CloseableHttpAsyncClient} per JVM. It is created lazily on
 * the first request, keeps connections alive, limits connections per host and in total, and is closed by a JVM
 * shutdown hook. If the shared client has been shut down it is rebuilt on the next request.
 * <p>
 * Alternatively a caller can pass its own started client; the caller then owns its lifecycle.
 */
// TODO use java 11 HttpClient
public class AsyncHttpClient {
    private static final Logger LOG = LoggerFactory.getLogger(AsyncHttpClient.class);

    static final int MAX_CONN_TOTAL = 200;
    static final int MAX_CONN_PER_ROUTE = 50;
    static final Timeout CONNECT_TIMEOUT = Timeout.ofSeconds(4);
    static final TimeValue VALIDATE_AFTER_INACTIVITY = TimeValue.ofSeconds(10);
    static final TimeValue TIME_TO_LIVE = TimeValue.ofMinutes(5);
    static final TimeValue EVICT_IDLE_AFTER = TimeValue.ofSeconds(30);

    /** Used when an instance has no timeout: how long to wait for a pooled connection. */
    static final Timeout DEFAULT_CONNECTION_REQUEST_TIMEOUT = Timeout.ofSeconds(30);
    /** Used when an instance has no timeout: how long to wait for the response. */
    static final Timeout DEFAULT_RESPONSE_TIMEOUT = Timeout.ofSeconds(60);

    private static final Object LOCK = new Object();
    private static volatile CloseableHttpAsyncClient sharedClient;
    private static volatile boolean shuttingDown = false;
    private static boolean shutdownHookRegistered = false;

    private final RequestConfig requestConfig;
    @Nullable
    private final CloseableHttpAsyncClient ownClient;

    public AsyncHttpClient() {
        this(null, null);
    }

    public AsyncHttpClient(Long timeout) {
        this(null, timeout);
    }

    /**
     * Use the given client instead of the shared one. The client must already be started; the caller is
     * responsible for closing it.
     */
    public AsyncHttpClient(CloseableHttpAsyncClient client, Long timeout) {
        this.ownClient = client;
        this.requestConfig = buildRequestConfig(timeout);
    }

    public void postAsyncWithoutResponse(String url, @Nullable Object data, Header... headers) {
        execute(url, data, headers);
    }

    /**
     * Sends the request and returns its future. Never throws; a request that cannot be sent returns a failed
     * future and is logged.
     */
    Future<SimpleHttpResponse> execute(String url, @Nullable Object data, Header... headers) {
        try {
            CloseableHttpAsyncClient client = ownClient != null ? ownClient : sharedClient();
            if (client == null) {
                LOG.warn("The async request to URL {} was skipped because the JVM is shutting down.", url);
                return CompletableFuture.failedFuture(new IllegalStateException("JVM is shutting down"));
            }
            if (isShutDown(client)) {
                // Only possible for an injected client: the shared one is rebuilt by sharedClient().
                LOG.error("The async request to URL {} was skipped because the HTTP client is {}.", url, client.getStatus());
                return CompletableFuture.failedFuture(new IllegalStateException("HTTP client is " + client.getStatus()));
            }

            SimpleRequestBuilder simpleRequestBuilder = SimpleRequestBuilder.post(url)
                    .setHeader("Content-Type", ContentType.APPLICATION_JSON.toString());
            appendHeadersAndPayload(simpleRequestBuilder, data, headers);
            simpleRequestBuilder.setRequestConfig(requestConfig);
            SimpleHttpRequest request = simpleRequestBuilder.build();

            return client.execute(request, new LoggingCallback(url));
        } catch (Exception e) {
            LOG.error("The async request to URL {} could not be sent because {}", url, e.getMessage(), e);
            return CompletableFuture.failedFuture(e);
        }
    }

    public static void appendHeadersAndPayload(SimpleRequestBuilder simpleRequestBuilder, @Nullable Object data, Header... headers) {
        for (Header header : headers) {
            simpleRequestBuilder.setHeader(header);
        }
        if (data != null) {
            String postString = data instanceof String ? data.toString() : JsonUtil.toJson(data);
            simpleRequestBuilder.setBody(postString, ContentType.APPLICATION_JSON);
        }
    }

    @SuppressWarnings("deprecation") // per-request connect timeout is still honoured by httpclient5 5.x
    static RequestConfig buildRequestConfig(@Nullable Long timeout) {
        if (timeout == null) {
            return RequestConfig.custom()
                    .setConnectionRequestTimeout(DEFAULT_CONNECTION_REQUEST_TIMEOUT)
                    .setResponseTimeout(DEFAULT_RESPONSE_TIMEOUT)
                    .build();
        }
        Timeout t = Timeout.ofMilliseconds(timeout);
        return RequestConfig.custom()
                .setConnectTimeout(t)
                .setConnectionRequestTimeout(t)
                .setResponseTimeout(t)
                .build();
    }

    /**
     * Returns the shared client, creating it on first use and rebuilding it if it has been shut down.
     * Returns null once the JVM shutdown hook has run.
     */
    static CloseableHttpAsyncClient sharedClient() {
        CloseableHttpAsyncClient client = sharedClient;
        if (client != null && !isShutDown(client)) {
            return client;
        }
        synchronized (LOCK) {
            if (shuttingDown) {
                return null;
            }
            client = sharedClient;
            if (client != null && !isShutDown(client)) {
                return client;
            }
            if (client != null) {
                LOG.warn("The shared async HTTP client is {}; creating a new one.", client.getStatus());
                client.close(CloseMode.IMMEDIATE);
            }
            client = createSharedClient();
            client.start();
            sharedClient = client;
            registerShutdownHook();
            return client;
        }
    }

    /**
     * A client is unusable once it is shutting down or shut down. INACTIVE is not checked: the I/O reactor
     * reports it for a short time right after start(), while the client already accepts requests.
     */
    static boolean isShutDown(CloseableHttpAsyncClient client) {
        IOReactorStatus status = client.getStatus();
        return status == IOReactorStatus.SHUTTING_DOWN || status == IOReactorStatus.SHUT_DOWN;
    }

    static CloseableHttpAsyncClient createSharedClient() {
        PoolingAsyncClientConnectionManager connectionManager = PoolingAsyncClientConnectionManagerBuilder.create()
                .setMaxConnTotal(MAX_CONN_TOTAL)
                .setMaxConnPerRoute(MAX_CONN_PER_ROUTE)
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(CONNECT_TIMEOUT)
                        .setValidateAfterInactivity(VALIDATE_AFTER_INACTIVITY)
                        .setTimeToLive(TIME_TO_LIVE)
                        .build())
                .setDefaultTlsConfig(TlsConfig.custom()
                        .setVersionPolicy(HttpVersionPolicy.FORCE_HTTP_1)
                        .build())
                .build();

        return HttpAsyncClients.custom()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(buildRequestConfig(null))
                // the client is shared by unrelated callers: never carry cookies from one request to another
                .disableCookieManagement()
                .setRetryStrategy(new NotExecutedRetryStrategy())
                .evictExpiredConnections()
                .evictIdleConnections(EVICT_IDLE_AFTER)
                .build();
    }

    /**
     * A pooled keep-alive connection can be closed by the server at the moment it is reused. The request then
     * fails with {@link RequestNotExecutedException}, which guarantees that nothing reached the server. Such a
     * request is retried once, also for non-idempotent methods like POST. Every other case keeps the default
     * behaviour: one retry, and only for idempotent methods.
     */
    static class NotExecutedRetryStrategy extends DefaultHttpRequestRetryStrategy {

        private static final int MAX_NOT_EXECUTED_RETRIES = 1;

        @Override
        public boolean retryRequest(HttpRequest request, IOException exception, int execCount, HttpContext context) {
            if (exception instanceof RequestNotExecutedException) {
                return execCount <= MAX_NOT_EXECUTED_RETRIES;
            }
            return super.retryRequest(request, exception, execCount, context);
        }
    }

    private static void registerShutdownHook() {
        if (shutdownHookRegistered) {
            return;
        }
        shutdownHookRegistered = true;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            CloseableHttpAsyncClient client;
            synchronized (LOCK) {
                shuttingDown = true;
                client = sharedClient;
                sharedClient = null;
            }
            if (client != null) {
                client.close(CloseMode.GRACEFUL);
            }
        }, "qsf-async-http-client-shutdown"));
    }

    /** Logs the outcome. Never throws, so a bad response cannot affect the shared client's I/O threads. */
    private static final class LoggingCallback implements FutureCallback<SimpleHttpResponse> {
        private final String url;

        private LoggingCallback(String url) {
            this.url = url;
        }

        @Override
        public void completed(SimpleHttpResponse response) {
            try {
                int code = response.getCode();
                LOG.debug("The async request to URL {} finished with code: {}", url, code);
                if (code >= 300) {
                    String body = response.getBody() != null ? response.getBodyText() : null;
                    LOG.error("The async request to URL {} failed with code: {} and body: {}", url, code, body);
                }
            } catch (Exception e) {
                LOG.error("Could not handle the response of the async request to URL {}", url, e);
            }
        }

        @Override
        public void failed(Exception e) {
            LOG.error("The async request to URL {} failed because {}", url, e.getMessage(), e);
        }

        @Override
        public void cancelled() {
            LOG.error("The async request to URL {} was canceled.", url);
        }
    }
}

package com.quasiris.qsf.commons.http;

import com.sun.net.httpserver.HttpServer;
import org.apache.hc.client5.http.async.methods.SimpleHttpResponse;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.apache.hc.client5.http.impl.async.HttpAsyncClients;
import org.apache.hc.core5.http.ConnectionClosedException;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.Method;
import org.apache.hc.core5.http.RequestNotExecutedException;
import org.apache.hc.core5.http.message.BasicHttpRequest;
import org.apache.hc.core5.io.CloseMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AsyncHttpClientTest {

    private HttpServer server;
    private String baseUrl;
    /** Remote ports seen by the server: one per TCP connection the client opened. */
    private final Set<Integer> clientPorts = ConcurrentHashMap.newKeySet();

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newFixedThreadPool(20));
        server.createContext("/ok", exchange -> {
            clientPorts.add(exchange.getRemoteAddress().getPort());
            exchange.getRequestBody().readAllBytes();
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.createContext("/error-no-body", exchange -> {
            exchange.getRequestBody().readAllBytes();
            // the JDK's built-in server closes the connection after this response on some Java versions
            // (seen on 11) and keeps it open on others (17, 21): say so explicitly, so the client does not reuse it
            exchange.getResponseHeaders().add("Connection", "close");
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void manyRequestsReuseConnectionsAndThreadCountStaysConstant() throws Exception {
        AsyncHttpClient client = new AsyncHttpClient(4000L);
        // warm up: starts the shared client and its I/O threads
        assertEquals(200, client.execute(baseUrl + "/ok", Map.of("a", 1)).get(5, TimeUnit.SECONDS).getCode());
        int threadsAfterWarmUp = countHttpClientThreads();

        int batches = 20;
        int batchSize = 10;
        for (int b = 0; b < batches; b++) {
            List<Future<SimpleHttpResponse>> futures = new ArrayList<>();
            for (int i = 0; i < batchSize; i++) {
                // a new instance per request, like callers that create AsyncHttpClient per service
                futures.add(new AsyncHttpClient(4000L).execute(baseUrl + "/ok", Map.of("i", i)));
            }
            for (Future<SimpleHttpResponse> f : futures) {
                assertEquals(200, f.get(5, TimeUnit.SECONDS).getCode());
            }
        }

        int requests = 1 + batches * batchSize;
        assertTrue(clientPorts.size() <= batchSize + 1,
                "expected connections to be reused, but " + requests + " requests used " + clientPorts.size() + " connections");
        assertEquals(threadsAfterWarmUp, countHttpClientThreads(), "number of HTTP client threads changed");
    }

    @Test
    void perInstanceTimeoutApplies() {
        Future<SimpleHttpResponse> future = new AsyncHttpClient(300L).execute(baseUrl + "/slow", null);
        ExecutionException e = assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        assertTrue(e.getCause() instanceof java.net.SocketTimeoutException, "unexpected cause: " + e.getCause());
    }

    @Test
    void errorResponseWithoutBodyDoesNotBreakSharedClient() throws Exception {
        AsyncHttpClient client = new AsyncHttpClient(4000L);
        assertEquals(500, client.execute(baseUrl + "/error-no-body", null).get(5, TimeUnit.SECONDS).getCode());
        assertEquals(200, client.execute(baseUrl + "/ok", null).get(5, TimeUnit.SECONDS).getCode());
    }

    @Test
    void deadSharedClientIsRebuilt() throws Exception {
        CloseableHttpAsyncClient first = AsyncHttpClient.sharedClient();
        first.close(CloseMode.IMMEDIATE);

        AsyncHttpClient client = new AsyncHttpClient(4000L);
        assertEquals(200, client.execute(baseUrl + "/ok", null).get(5, TimeUnit.SECONDS).getCode());
        assertNotSame(first, AsyncHttpClient.sharedClient());
        assertSame(AsyncHttpClient.sharedClient(), AsyncHttpClient.sharedClient());
    }

    @Test
    void injectedClientIsUsedAndNotClosed() throws Exception {
        try (CloseableHttpAsyncClient own = HttpAsyncClients.createDefault()) {
            own.start();
            AsyncHttpClient client = new AsyncHttpClient(own, 4000L);
            assertEquals(200, client.execute(baseUrl + "/ok", null).get(5, TimeUnit.SECONDS).getCode());
            assertEquals(200, client.execute(baseUrl + "/ok", null).get(5, TimeUnit.SECONDS).getCode());
        }
    }

    @Test
    void closedInjectedClientFailsWithoutThrowing() {
        CloseableHttpAsyncClient own = HttpAsyncClients.createDefault();
        own.start();
        own.close(CloseMode.IMMEDIATE);
        AsyncHttpClient client = new AsyncHttpClient(own, 4000L);
        client.postAsyncWithoutResponse(baseUrl + "/ok", null);
        assertThrows(ExecutionException.class, () -> client.execute(baseUrl + "/ok", null).get(5, TimeUnit.SECONDS));
    }

    @Test
    void notExecutedPostIsRetriedOnce() {
        AsyncHttpClient.NotExecutedRetryStrategy strategy = new AsyncHttpClient.NotExecutedRetryStrategy();
        HttpRequest post = new BasicHttpRequest(Method.POST, "/ok");
        HttpClientContext context = HttpClientContext.create();

        assertTrue(strategy.retryRequest(post, new RequestNotExecutedException(), 1, context));
        assertFalse(strategy.retryRequest(post, new RequestNotExecutedException(), 2, context));
        // the request may have reached the server: a POST must not be sent twice
        assertFalse(strategy.retryRequest(post, new ConnectionClosedException(), 1, context));
        assertFalse(strategy.retryRequest(post, new IOException("reset"), 1, context));
    }

    private static int countHttpClientThreads() {
        return (int) Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.isAlive() && t.getName().startsWith("httpclient-"))
                .count();
    }
}

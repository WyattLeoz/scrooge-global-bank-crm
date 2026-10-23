package com.scrooge.crm.engagementoutreach.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A tiny HTTP server standing in for Cognito's token endpoint, User Management and Client
 * Management, so the integrated-mode adapters are tested with no other service running. Each path
 * answers with a configurable status, body and delay, and records the bodies it received.
 */
public final class StubServer implements AutoCloseable {

    public static final String TOKEN_PATH = "/oauth2/token";

    private final HttpServer server;
    private final Map<String, Response> responses = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();
    private final Map<String, List<String>> bodies = new ConcurrentHashMap<>();

    public record Response(int status, String body, Duration delay) {
    }

    public StubServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            hits.computeIfAbsent(path, p -> new AtomicInteger()).incrementAndGet();
            bodies.computeIfAbsent(path, p -> new CopyOnWriteArrayList<>())
                    .add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            Response response = responses.getOrDefault(path, new Response(404, "{}", Duration.ZERO));
            try {
                Thread.sleep(response.delay().toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            try {
                exchange.sendResponseHeaders(response.status(), bytes.length == 0 ? -1 : bytes.length);
                if (bytes.length > 0) {
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(bytes);
                    }
                }
            } catch (IOException clientGaveUp) {
                // The caller timed out first; nothing to do.
            } finally {
                exchange.close();
            }
        });
        server.start();
        answer(TOKEN_PATH, 200, "{\"access_token\":\"machine-token\",\"token_type\":\"Bearer\",\"expires_in\":3600}");
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public StubServer answer(String path, int status, String body) {
        return answer(path, status, body, Duration.ZERO);
    }

    public StubServer answer(String path, int status, String body, Duration delay) {
        responses.put(path, new Response(status, body, delay));
        return this;
    }

    public int hits(String path) {
        AtomicInteger count = hits.get(path);
        return count == null ? 0 : count.get();
    }

    public List<String> bodies(String path) {
        return bodies.getOrDefault(path, List.of());
    }

    @Override
    public void close() {
        server.stop(0);
    }
}

package com.scrooge.crm.usermanagement.api;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Sends the service a few requests of its own as soon as its port opens, before it reports ready.
 *
 * <p>{@link AuthorizationCheckWarmUp} warms the check in-process, but the web and security layers
 * set themselves up on the first request they serve, and a burst arriving first waits for that
 * together. The service has no token it could call itself with, so these requests carry none that
 * is valid and are refused with 401: that is enough to take them through the server, the security
 * filters and token parsing. Measured locally, the in-process warm-up plus these took a burst of
 * 105 first sign-ins from all over 250 ms to none ({@code AuthorizationBurstIT}).
 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "crm.authorization-check.warm-up.enabled", havingValue = "true")
class RefusedRequestWarmUp implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RefusedRequestWarmUp.class);

    /** After the web server starts ({@code Integer.MAX_VALUE - 2048}), before the context is ready. */
    static final int PHASE = Integer.MAX_VALUE - 1536;
    private static final int REQUESTS = 20;

    private final WebServerApplicationContext context;
    private volatile boolean running;

    RefusedRequestWarmUp(WebServerApplicationContext context) {
        this.context = context;
    }

    @Override
    public void start() {
        long started = System.nanoTime();
        int sent = 0;
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(
                            "http://localhost:" + context.getWebServer().getPort() + "/internal/v1/authorization-checks"))
                    .timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer warm-up")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build();
            for (; sent < REQUESTS; sent++) {
                http.send(request, HttpResponse.BodyHandlers.discarding());
            }
            log.info("Authorization check warm-up: {} refused requests to itself in {} ms", sent,
                    Duration.ofNanos(System.nanoTime() - started).toMillis());
        } catch (Exception failure) {
            // An optimisation only: never stop the service starting over it.
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Authorization check warm-up stopped after {} requests to itself: {}", sent,
                    failure.getClass().getSimpleName());
        }
        running = true;
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return PHASE;
    }
}

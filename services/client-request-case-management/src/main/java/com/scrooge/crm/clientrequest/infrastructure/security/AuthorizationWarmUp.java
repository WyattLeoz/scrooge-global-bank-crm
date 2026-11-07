package com.scrooge.crm.clientrequest.infrastructure.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerConfiguration;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Component;

/**
 * Takes the staff-access check through its one-time setup after the port opens and before the
 * service reports ready, as Client Management's {@code AuthorizationWarmUp} does.
 *
 * <p>Every /api/** request waits on User Management's answer. On a just-started task each piece of
 * that path sets itself up on first use: the machine token (a burst fetches one per request), Cognito's
 * signing keys, the HTTP client and JSON mapping, and the web and security layers. Measured in Client
 * Management with both services running, a burst of 105 first sign-ins arriving first made 105 token
 * fetches and 11 refusals; after its warm-up, none of either.
 *
 * <p>No staff token is available here, so it does the parts it can: asks the token decoder to check a
 * throwaway token (fetching the signing keys), sends User Management checks for a subject no user has
 * (fetching and caching the machine token; User Management refuses them and writes nothing), and sends
 * itself requests that are refused with 401. Failures only log, and the User Management breaker is
 * reset afterwards so a dependency that was down during startup does not count against it.
 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "crm.staff-access.warm-up.enabled", havingValue = "true")
class AuthorizationWarmUp implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(AuthorizationWarmUp.class);

    /** After the web server starts ({@code Integer.MAX_VALUE - 2048}), before the context is ready. */
    static final int PHASE = Integer.MAX_VALUE - 1536;
    private static final int CHECKS = 20;
    private static final int REFUSED_REQUESTS = 20;

    private final WebServerApplicationContext context;
    private final UserManagementAuthorizationClient userManagement;
    private final ObjectProvider<JwtDecoder> decoder;
    private final CircuitBreakerRegistry breakers;
    private volatile boolean running;

    AuthorizationWarmUp(WebServerApplicationContext context, UserManagementAuthorizationClient userManagement,
            ObjectProvider<JwtDecoder> decoder, CircuitBreakerRegistry breakers) {
        this.context = context;
        this.userManagement = userManagement;
        this.decoder = decoder;
        this.breakers = breakers;
    }

    @Override
    public void start() {
        long started = System.nanoTime();
        String keys = attempt(this::fetchSigningKeys);
        String checks = attempt(this::checkUnknownSubject);
        String refused = attempt(this::sendRefusedRequests);
        breakers.circuitBreaker(CircuitBreakerConfiguration.USER_MANAGEMENT).reset();
        log.info("Authorization warm-up in {} ms: signing keys {}, User Management checks {}, refused requests {}",
                Duration.ofNanos(System.nanoTime() - started).toMillis(), keys, checks, refused);
        running = true;
    }

    private void fetchSigningKeys() throws Exception {
        JwtDecoder cognito = decoder.getIfUnique();
        if (cognito == null) {
            return;
        }
        RSAKey throwaway = new RSAKeyGenerator(2048).keyID("warm-up").generate();
        var claims = new JWTClaimsSet.Builder().subject("warm-up")
                .expirationTime(Date.from(Instant.now().plusSeconds(60))).build();
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("warm-up").build(), claims);
        token.sign(new RSASSASigner(throwaway));
        try {
            cognito.decode(token.serialize());
        } catch (RuntimeException expected) {
            // Refused: its key is not one of Cognito's. Looking for it fetched Cognito's keys.
        }
    }

    private void checkUnknownSubject() {
        RuntimeException last = null;
        for (int i = 0; i < CHECKS; i++) {
            Jwt unknown = Jwt.withTokenValue("warm-up").header("alg", "none").subject("warm-up-" + UUID.randomUUID())
                    .claim("origin_jti", "warm-up-" + UUID.randomUUID())
                    .claim("auth_time", Instant.now().minusSeconds(60)).build();
            try {
                userManagement.check(unknown, false);
            } catch (UserManagementAuthorizationClient.StaffAccessDenied expected) {
                // User Management answered: no such user.
            } catch (RuntimeException failure) {
                last = failure;
            }
        }
        if (last != null) {
            throw last;
        }
    }

    private void sendRefusedRequests() throws Exception {
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            for (int i = 0; i < REFUSED_REQUESTS; i++) {
                http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + context.getWebServer().getPort()
                                + "/api/v1/cases/" + UUID.randomUUID()))
                        .timeout(Duration.ofSeconds(5))
                        .header("Authorization", "Bearer warm-up")
                        .GET().build(), HttpResponse.BodyHandlers.discarding());
            }
        }
    }

    /** An optimisation only: never stop the service starting over it. */
    private static String attempt(Step step) {
        try {
            step.run();
            return "done";
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return "stopped (" + failure.getClass().getSimpleName() + ")";
        }
    }

    @FunctionalInterface
    private interface Step {
        void run() throws Exception;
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

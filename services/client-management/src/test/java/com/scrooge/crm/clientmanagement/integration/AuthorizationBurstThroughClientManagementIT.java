package com.scrooge.crm.clientmanagement.integration;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.scrooge.crm.clientmanagement.infrastructure.cognito.JwkSetTestDecoder;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import com.scrooge.crm.clientmanagement.infrastructure.resilience.CircuitBreakerConfiguration;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Opt-in measurement, not a pass/fail check: a burst of first sign-ins sent to Client Management,
 * which checks each one with a separately running User Management over real HTTP, the path the
 * JMeter test takes. Client Management starts cold here, with its real 250 ms timeout, breaker,
 * machine-token fetch and JWK set fetch.
 *
 * <p>Start User Management's {@code AuthorizationServeIT} first, then run this with
 * {@code -Dburst=true -Dburst.dir=<the same dir>}. A local fake Cognito serves the JWK set and the
 * machine token; {@code -Dburst.token-delay-ms} slows its token answer to Cognito's speed. Every
 * request reads a client that does not exist, so a 404 means the authorization check passed.
 */
@EnabledIfSystemProperty(named = "burst", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "crm.user-management.warm-up.enabled=${burst.warm-up:true}")
@ActiveProfiles("test")
@Import(AuthorizationBurstThroughClientManagementIT.LocalJwkSet.class)
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class AuthorizationBurstThroughClientManagementIT {

    private static final Path DIR = Path.of(System.getProperty("burst.dir", "target/serve"));
    private static final long CALLER_TIMEOUT_MS = 250;
    private static final AtomicInteger TOKEN_REQUESTS = new AtomicInteger();
    private static final AtomicInteger JWKS_REQUESTS = new AtomicInteger();
    private static final RSAKey KEY;
    private static final String UM_PORT;
    private static final HttpServer COGNITO;

    static {
        try {
            long until = System.nanoTime() + Duration.ofMinutes(5).toNanos();
            while (!Files.exists(DIR.resolve("ready"))) {
                if (System.nanoTime() > until) {
                    throw new IllegalStateException("User Management never wrote " + DIR.resolve("ready"));
                }
                Thread.sleep(500);
            }
            UM_PORT = Files.readString(DIR.resolve("ready")).strip();
            KEY = RSAKey.parse(Files.readString(DIR.resolve("key.json")));
            COGNITO = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            COGNITO.setExecutor(Executors.newCachedThreadPool());
            COGNITO.createContext("/jwks.json", exchange -> {
                JWKS_REQUESTS.incrementAndGet();
                respond(exchange, new JWKSet(KEY.toPublicJWK()).toString());
            });
            COGNITO.createContext("/oauth2/token", exchange -> {
                TOKEN_REQUESTS.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                sleep(Long.getLong("burst.token-delay-ms", 0));
                respond(exchange, "{\"access_token\":\"" + machineToken()
                        + "\",\"token_type\":\"Bearer\",\"expires_in\":3600}");
            });
            COGNITO.start();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void endpoints(DynamicPropertyRegistry registry) {
        String cognito = "http://127.0.0.1:" + COGNITO.getAddress().getPort();
        registry.add("crm.user-management.base-url", () -> "http://localhost:" + UM_PORT);
        registry.add("spring.security.oauth2.client.provider.user-management-cognito.token-uri",
                () -> cognito + "/oauth2/token");
        registry.add("burst.jwk-set-uri", () -> cognito + "/jwks.json");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class LocalJwkSet {
        @Bean
        @Primary
        JwtDecoder localJwkSetDecoder(CognitoProperties properties,
                org.springframework.core.env.Environment environment) {
            return JwkSetTestDecoder.forJwkSet(environment.getRequiredProperty("burst.jwk-set-uri"), properties);
        }
    }

    @Autowired
    private CognitoProperties cognito;

    @Autowired
    private CircuitBreakerRegistry breakers;

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    void measureColdWarmAndExistingBursts() throws Exception {
        Map<String, List<Caller>> groups = new TreeMap<>();
        for (String line : Files.readAllLines(DIR.resolve("users.txt"))) {
            String[] parts = line.split(" ");
            groups.computeIfAbsent(parts[0], k -> new ArrayList<>())
                    .add(new Caller(parts[1], "family-" + UUID.randomUUID(),
                            Instant.ofEpochSecond(Long.parseLong(parts[2]))));
        }
        System.out.printf("%nBurst of %d callers through Client Management, %d CPUs visible to the JVM%n",
                groups.get("cold").size(), Runtime.getRuntime().availableProcessors());
        try {
            // Optional priming before the "cold" burst, to find what the cold start is made of:
            // requests refused for their token (no User Management call), then real requests one at a time.
            for (int i = 0; i < Integer.getInteger("burst.prime-refused", 0); i++) {
                http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/clients/"
                        + UUID.randomUUID())).header("Authorization", "Bearer warm-up").GET().build(),
                        HttpResponse.BodyHandlers.discarding());
            }
            for (int i = 0; i < Integer.getInteger("burst.prime", 0); i++) {
                burst(null, List.of(groups.get("warmup").get(i % groups.get("warmup").size())));
            }
            burst("1. cold Client Management, first sign-ins", groups.get("cold"));

            long warmUntil = System.nanoTime() + Duration.ofSeconds(Long.getLong("burst.warm-seconds", 20)).toNanos();
            int warmRequests = 0;
            while (System.nanoTime() < warmUntil) {
                burst(null, groups.get("warmup"));
                warmRequests += groups.get("warmup").size();
            }
            System.out.printf("   (warm-up: %d requests from %d other users)%n", warmRequests,
                    groups.get("warmup").size());
            breakers.circuitBreaker(CircuitBreakerConfiguration.USER_MANAGEMENT).reset();

            burst("2. warm, first sign-ins", groups.get("warm"));
            burst("3. warm, existing sessions", groups.get("warm"));
        } finally {
            Files.writeString(DIR.resolve("done"), "done");
            COGNITO.stop(0);
        }
    }

    private record Caller(String subject, String originJti, Instant authTime) {
    }

    private void burst(String label, List<Caller> callers) throws Exception {
        int tokensBefore = TOKEN_REQUESTS.get();
        int jwksBefore = JWKS_REQUESTS.get();
        ExecutorService threads = Executors.newFixedThreadPool(callers.size());
        CountDownLatch ready = new CountDownLatch(callers.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<long[]>> futures = new ArrayList<>();
        for (Caller caller : callers) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                            + "/api/v1/clients/" + UUID.randomUUID()))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + userToken(caller))
                    .GET().build();
            futures.add(threads.submit(() -> {
                ready.countDown();
                go.await();
                long started = System.nanoTime();
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                return new long[] {(System.nanoTime() - started) / 1_000_000, response.statusCode()};
            }));
        }
        ready.await();
        go.countDown();
        List<Long> latencies = new ArrayList<>();
        Map<Integer, Integer> statuses = new TreeMap<>();
        for (Future<long[]> future : futures) {
            long[] outcome = future.get();
            latencies.add(outcome[0]);
            statuses.merge((int) outcome[1], 1, Integer::sum);
        }
        threads.shutdown();
        if (label == null) {
            return;
        }
        Collections.sort(latencies);
        long over = latencies.stream().filter(ms -> ms > CALLER_TIMEOUT_MS).count();
        System.out.printf("%n%s: caller p50=%dms p95=%dms max=%dms, over %dms: %d of %d%n", label,
                pct(latencies, 50), pct(latencies, 95), latencies.getLast(), CALLER_TIMEOUT_MS, over,
                latencies.size());
        System.out.printf("   statuses %s (404 = check passed, 503 = check failed or breaker open)%n", statuses);
        System.out.printf("   machine-token requests %d, JWK set fetches %d, breaker %s%n",
                TOKEN_REQUESTS.get() - tokensBefore, JWKS_REQUESTS.get() - jwksBefore,
                breakers.circuitBreaker(CircuitBreakerConfiguration.USER_MANAGEMENT).getState());
    }

    private String userToken(Caller caller) throws Exception {
        String clientId = cognito.allowedClientIds().iterator().next();
        var claims = new JWTClaimsSet.Builder().issuer(cognito.issuerUri().toString()).subject(caller.subject())
                .expirationTime(Date.from(Instant.now().plusSeconds(3600))).claim("token_use", "access")
                .claim("client_id", clientId).claim("scope", cognito.scopes().clientsRead())
                .claim("origin_jti", caller.originJti()).claim("auth_time", caller.authTime().getEpochSecond())
                .build();
        return sign(claims);
    }

    private static String machineToken() {
        var claims = new JWTClaimsSet.Builder().issuer("https://issuer.invalid/placeholder")
                .subject("test-client-service").expirationTime(Date.from(Instant.now().plusSeconds(3600)))
                .claim("token_use", "access").claim("client_id", "test-client-service")
                .claim("scope", "user-management/authorization.check").build();
        try {
            return sign(claims);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sign(JWTClaimsSet claims) throws Exception {
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(KEY));
        return jwt.serialize();
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static long pct(List<Long> sorted, int percentile) {
        int index = (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, index));
    }
}

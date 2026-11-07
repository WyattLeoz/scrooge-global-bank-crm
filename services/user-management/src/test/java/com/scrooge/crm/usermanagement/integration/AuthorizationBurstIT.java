package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.infrastructure.security.CognitoAccessTokenValidator;
import com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthProperties;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Opt-in measurement, not a pass/fail check: a burst of first sign-ins against the internal
 * authorization check over real HTTP, the way Client Management sends them, with a real PostgreSQL.
 *
 * <p>Run with {@code -Dburst=true}. It prints, for a cold burst, a warm burst and a burst on
 * existing sessions, the latency each caller saw and User Management's own breakdown from the
 * slow-check log. Every request carries one signed machine token, as Client Management's cached
 * token does. The database is a local container, not Aurora, and the CPU is this machine's unless
 * the JVM is run inside a CPU-limited container; read the numbers with that in mind.
 */
@EnabledIfSystemProperty(named = "burst", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "crm.service-auth.machine-clients.client-service=burst-client",
        "spring.datasource.hikari.maximum-pool-size=20",
        "spring.datasource.hikari.minimum-idle=20",
        "crm.authorization-check.slow-log-threshold=0ms",
        "crm.authorization-check.warm-up.enabled=${burst.warm-up:false}"})
@Import({AuditDispatchTestConfiguration.class, AuthorizationBurstIT.SignedTokens.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
@ExtendWith(OutputCaptureExtension.class)
class AuthorizationBurstIT {

    private static final RSAKey KEY = key();
    private static final int USERS = Integer.getInteger("burst.users", 105);
    private static final long CALLER_TIMEOUT_MS = 250;
    private static final Pattern LOG_LINE = Pattern.compile("Slow authorization check: (.*)");
    private static final Pattern FIELD = Pattern.compile("(\\w+)=(\\S+)");

    @TestConfiguration(proxyBeanMethods = false)
    static class SignedTokens {
        @Bean
        @Primary
        JwtDecoder signedDecoder(ServiceAuthProperties properties) throws Exception {
            var decoder = NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
            decoder.setJwtValidator(CognitoAccessTokenValidator.forProperties(properties));
            return decoder;
        }
    }

    private final CrmUserRepository users;
    private final AdvancingClock clock;
    private final TransactionTemplate transactions;
    private final int port;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String token = machineToken();

    AuthorizationBurstIT(CrmUserRepository users, AdvancingClock clock, PlatformTransactionManager transactionManager,
            @LocalServerPort int port) {
        this.users = users;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
        this.port = port;
    }

    @Test
    void measureColdWarmAndExistingBursts(CapturedOutput output) throws Exception {
        clock.reset(Instant.now());
        System.out.printf("%nBurst of %d callers, %d CPUs visible to the JVM%n", USERS,
                Runtime.getRuntime().availableProcessors());

        List<Caller> cold = callers(USERS);
        List<Caller> warmUp = callers(10);
        List<Caller> warm = callers(USERS);

        // Optional priming before the "cold" burst: N real first sign-ins over HTTP, one at a time.
        for (Caller primer : callers(Integer.getInteger("burst.prime", 0))) {
            burst(null, List.of(primer), output);
        }
        // Or N requests refused for their token: the path a service can send itself without one.
        for (int i = 0; i < Integer.getInteger("burst.prime-refused", 0); i++) {
            HttpResponse<String> refused = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                            + "/internal/v1/authorization-checks"))
                    .header("Authorization", "Bearer " + System.getProperty("burst.prime-token", "not-a-token"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(refused.statusCode()).isEqualTo(401);
        }

        Result coldResult = burst("1. cold, first sign-ins", cold, output);

        // Warm-up on other users only: their first sign-ins, then a few seconds of ordinary checks.
        long warmUntil = System.nanoTime() + Duration.ofSeconds(Long.getLong("burst.warm-seconds", 20)).toNanos();
        int warmRequests = 0;
        while (System.nanoTime() < warmUntil) {
            burst(null, warmUp, output);
            warmRequests += warmUp.size();
        }
        System.out.printf("   (warm-up: %d checks from %d other users)%n", warmRequests, warmUp.size());

        Result warmResult = burst("2. warm, first sign-ins", warm, output);
        Result existingResult = burst("3. warm, existing sessions", warm, output);

        assertThat(coldResult.statuses()).containsOnlyKeys(200);
        assertThat(warmResult.statuses()).containsOnlyKeys(200);
        assertThat(existingResult.statuses()).containsOnlyKeys(200);
    }

    private record Caller(String subject, String originJti, Instant authTime) {
    }

    private record Result(Map<Integer, Integer> statuses) {
    }

    private List<Caller> callers(int count) {
        Instant authTime = clock.instant().minusSeconds(60);
        List<Caller> created = new ArrayList<>();
        transactions.executeWithoutResult(status -> {
            for (int i = 0; i < count; i++) {
                UUID id = UUID.randomUUID();
                CrmUser user = CrmUser.invite(id, "Burst", "Caller", "burst-" + id + "@example.test", Role.AGENT,
                        authTime.minus(Duration.ofDays(1)));
                user.activate("burst-sub-" + id, authTime.minus(Duration.ofHours(1)));
                users.save(user);
                created.add(new Caller("burst-sub-" + id, "family-" + id, authTime));
            }
        });
        return created;
    }

    private Result burst(String label, List<Caller> callers, CapturedOutput output) throws Exception {
        int logStart = output.getOut().length();
        ExecutorService threads = Executors.newFixedThreadPool(callers.size());
        CountDownLatch ready = new CountDownLatch(callers.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<long[]>> futures = new ArrayList<>();
        for (Caller caller : callers) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                            + "/internal/v1/authorization-checks"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""
                            {"subject":"%s","originJti":"%s","authTime":"%s",
                             "activityEligible":true,"userInitiated":false}
                            """.formatted(caller.subject(), caller.originJti(), caller.authTime())))
                    .build();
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
        if (label != null) {
            Thread.sleep(200); // let the server's last log lines reach the captured output
            report(label, latencies, statuses, output.getOut().substring(logStart));
        }
        return new Result(statuses);
    }

    private static void report(String label, List<Long> latencies, Map<Integer, Integer> statuses, String log) {
        Collections.sort(latencies);
        long over = latencies.stream().filter(ms -> ms > CALLER_TIMEOUT_MS).count();
        System.out.printf("%n%s: caller p50=%dms p95=%dms max=%dms, over %dms: %d of %d, statuses %s%n", label,
                pct(latencies, 50), pct(latencies, 95), latencies.getLast(), CALLER_TIMEOUT_MS, over,
                latencies.size(), statuses);

        Map<String, List<Long>> fields = new TreeMap<>();
        Map<String, Integer> paths = new TreeMap<>();
        Matcher line = LOG_LINE.matcher(log);
        while (line.find()) {
            Matcher field = FIELD.matcher(line.group(1));
            while (field.find()) {
                if (field.group(1).equals("path")) {
                    paths.merge(field.group(2), 1, Integer::sum);
                } else if (field.group(2).matches("-?\\d+")) {
                    fields.computeIfAbsent(field.group(1), k -> new ArrayList<>()).add(Long.parseLong(field.group(2)));
                }
            }
        }
        System.out.printf("   inside User Management (%s):%n", paths);
        for (String name : List.of("totalMs", "beforeAndAfterMs", "transactionMs", "bodyMs", "firstReadMs",
                "lockWaitMs", "establishMs", "poolWaitingAtStart")) {
            List<Long> values = fields.getOrDefault(name, List.of());
            if (values.isEmpty()) {
                continue;
            }
            List<Long> sorted = new ArrayList<>(values);
            Collections.sort(sorted);
            System.out.printf("   %-20s p50=%-5d p95=%-5d max=%d%n", name, pct(sorted, 50), pct(sorted, 95),
                    sorted.getLast());
        }
    }

    private static long pct(List<Long> sorted, int percentile) {
        int index = (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, index));
    }

    private static RSAKey key() {
        try {
            return new RSAKeyGenerator(2048).generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String machineToken() {
        try {
            var claims = new JWTClaimsSet.Builder().issuer("https://issuer.invalid/placeholder").subject("burst-client")
                    .expirationTime(Date.from(Instant.now().plusSeconds(3600))).claim("token_use", "access")
                    .claim("client_id", "burst-client").claim("scope", "user-management/authorization.check").build();
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).build(), claims);
            jwt.sign(new RSASSASigner(KEY));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

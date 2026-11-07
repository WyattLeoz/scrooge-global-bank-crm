package com.scrooge.crm.usermanagement.integration;

import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.infrastructure.security.CognitoAccessTokenValidator;
import com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthProperties;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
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
 * Opt-in harness, not a check: serves User Management on a fixed port so Client Management's
 * {@code AuthorizationBurstThroughClientManagementIT} can send it a burst over real HTTP.
 *
 * <p>Run with {@code -Dserve=true -Dserve.dir=<dir>}. It writes {@code key.json} (the signing key
 * the other side's fake Cognito issues machine tokens with), {@code users.txt} (one
 * {@code group subject authTime} line per seeded user) and then {@code ready}, and stays up until
 * {@code done} appears or {@code serve.minutes} pass. The startup warm-up runs as deployed unless
 * {@code -Dserve.warm-up=false}.
 */
@EnabledIfSystemProperty(named = "serve", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
        "server.port=${serve.port:18081}",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.datasource.hikari.maximum-pool-size=20",
        "spring.datasource.hikari.minimum-idle=20",
        "crm.authorization-check.slow-log-threshold=0ms",
        "crm.authorization-check.warm-up.enabled=${serve.warm-up:true}"})
@Import({AuditDispatchTestConfiguration.class, AuthorizationServeIT.SignedTokens.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class AuthorizationServeIT {

    private static final RSAKey KEY = key();
    private static final Path DIR = Path.of(System.getProperty("serve.dir", "target/serve"));
    private static final int USERS = Integer.getInteger("serve.users", 105);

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

    AuthorizationServeIT(CrmUserRepository users, AdvancingClock clock, PlatformTransactionManager transactionManager) {
        this.users = users;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Test
    void serveUntilDone() throws Exception {
        clock.reset(Instant.now());
        Instant authTime = clock.instant().minusSeconds(60);
        List<String> lines = new ArrayList<>();
        seed("cold", USERS, authTime, lines);
        seed("warmup", 10, authTime, lines);
        seed("warm", USERS, authTime, lines);

        Files.createDirectories(DIR);
        Files.deleteIfExists(DIR.resolve("done"));
        Files.writeString(DIR.resolve("key.json"), KEY.toJSONString());
        Files.write(DIR.resolve("users.txt"), lines);
        Files.writeString(DIR.resolve("ready"), System.getProperty("serve.port", "18081"));
        System.out.printf("%nServing on port %s, %d CPUs visible to the JVM; waiting for %s%n",
                System.getProperty("serve.port", "18081"), Runtime.getRuntime().availableProcessors(),
                DIR.resolve("done"));

        long until = System.nanoTime() + Duration.ofMinutes(Long.getLong("serve.minutes", 15)).toNanos();
        while (!Files.exists(DIR.resolve("done")) && System.nanoTime() < until) {
            Thread.sleep(500);
        }
        Files.deleteIfExists(DIR.resolve("ready"));
    }

    private void seed(String group, int count, Instant authTime, List<String> lines) {
        transactions.executeWithoutResult(status -> {
            for (int i = 0; i < count; i++) {
                UUID id = UUID.randomUUID();
                CrmUser user = CrmUser.invite(id, "Burst", "Caller", "burst-" + id + "@example.test", Role.AGENT,
                        authTime.minus(Duration.ofDays(1)));
                user.activate("burst-sub-" + id, authTime.minus(Duration.ofHours(1)));
                users.save(user);
                lines.add(group + " burst-sub-" + id + " " + authTime.getEpochSecond());
            }
        });
    }

    private static RSAKey key() {
        try {
            return new RSAKeyGenerator(2048).keyID("burst").generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.AuditAction;
import com.scrooge.crm.usermanagement.domain.AuditChange;
import com.scrooge.crm.usermanagement.domain.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.AuditEvent;
import com.scrooge.crm.usermanagement.domain.AuditField;
import com.scrooge.crm.usermanagement.domain.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.AuditPayload;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.SessionIdentity;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Proves the audit payload genuinely round-trips through a PostgreSQL {@code jsonb}
 * column.
 *
 * <p>This is not a formality. Before {@code @JdbcTypeCode(SqlTypes.JSON)} was added,
 * Hibernate bound the payload {@code String} as {@code varchar} and PostgreSQL
 * rejected the INSERT - a latent write bug that {@code ddl-auto: validate} cannot
 * catch, because the mapping is only wrong at write time and nothing wrote the table
 * yet.
 *
 * <p>The assertions use {@code jsonb_typeof} and the {@code ->} / {@code ->>}
 * operators, which fail outright on a {@code text} column. That is what makes this a
 * real jsonb test rather than a string comparison that would pass either way.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(AuditPayloadJsonbIT.TestSecurityConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class AuditPayloadJsonbIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant NOW = Instant.parse("2026-09-12T01:00:00Z");

    private final AuditOutboxRepository outbox;
    private final EntityManager entityManager;

    AuditPayloadJsonbIT(AuditOutboxRepository outbox, EntityManager entityManager) {
        this.outbox = outbox;
        this.entityManager = entityManager;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestSecurityConfiguration {

        @Bean
        JwtDecoder jwtDecoder() {
            return token -> {
                throw new UnsupportedOperationException("JWT decoding is outside this mapping test");
            };
        }
    }

    @Test
    @Transactional
    void aSanitizedPayloadIsStoredAsQueryableJsonb() {
        AuditChangeSet changes = AuditChangeSet.of(
                new AuditChange(AuditField.ROLE, "AGENT", "ADMIN"),
                AuditChange.set(AuditField.FIRST_NAME, "Ada"));
        UUID eventId = UUID.randomUUID();
        AuditEvent event = AuditEvent.of(eventId, AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED,
                null, null, NOW, new CorrelationId("jsonb-round-trip"), AuditPayload.of(changes));

        outbox.saveAndFlush(AuditOutbox.pending(
                event, AuditIdempotencyKey.forRequest(event.action(), "jsonb-round-trip"), NOW));
        entityManager.clear();

        // jsonb_typeof and -> only exist for jsonb; on a text column these throw.
        Object payloadType = entityManager
                .createNativeQuery("select jsonb_typeof(payload) from audit_outbox where event_id = :eventId")
                .setParameter("eventId", eventId)
                .getSingleResult();
        assertThat(payloadType).isEqualTo("object");

        Object roleAfter = entityManager
                .createNativeQuery(
                        "select payload -> 'ROLE' ->> 'after' from audit_outbox where event_id = :eventId")
                .setParameter("eventId", eventId)
                .getSingleResult();
        assertThat(roleAfter).isEqualTo("ADMIN");

        Object firstNameBefore = entityManager
                .createNativeQuery(
                        "select payload -> 'FIRST_NAME' ->> 'before' from audit_outbox where event_id = :eventId")
                .setParameter("eventId", eventId)
                .getSingleResult();
        // An absent side is stored as the empty string, not null, so a reader never has
        // to tell "no previous value" from "previous value was null".
        assertThat(firstNameBefore).isEqualTo("");
    }

    @Test
    @Transactional
    void theDigestSurvivesARoundTripEvenThoughJsonbRewritesThePayload() {
        UUID eventId = UUID.randomUUID();
        AuditEvent event = AuditEvent.of(eventId, AuditAction.USER_DISABLED, AuditOutcome.SUCCEEDED,
                null, null, NOW, new CorrelationId("jsonb-equality"),
                AuditPayload.of(AuditChangeSet.of(
                        new AuditChange(AuditField.ACCOUNT_STATUS, "ACTIVE", "DISABLED"))));

        outbox.saveAndFlush(AuditOutbox.pending(
                event, AuditIdempotencyKey.forRequest(event.action(), "jsonb-equality"), NOW));
        entityManager.clear();

        AuditOutbox reloaded = outbox.findByEventId(eventId).orElseThrow();

        // The digest is what the final store compares to tell an identical retry from a
        // conflicting replacement, so it has to survive persistence exactly.
        assertThat(reloaded.asEvent().contentDigest()).isEqualTo(event.contentDigest());

        // Every other field round-trips unchanged.
        assertThat(reloaded.asEvent())
                .usingRecursiveComparison()
                .ignoringFields("payload")
                .isEqualTo(event);

        // The payload is semantically intact but NOT byte-identical: PostgreSQL's jsonb
        // reorders object keys and inserts a space after each colon. This is exactly why
        // the digest is stored rather than recomputed on read — recomputing it here
        // would produce a different value and a redelivery would look like a conflict.
        String storedPayload = reloaded.asEvent().payload().json();
        assertThat(storedPayload)
                .contains("\"before\": \"ACTIVE\"")
                .contains("\"after\": \"DISABLED\"")
                .isNotEqualTo(event.payload().json());
    }

    @Test
    @Transactional
    void anEmptyPayloadIsStillAJsonObject() {
        UUID eventId = UUID.randomUUID();
        AuditEvent event = AuditEvent.of(eventId, AuditAction.LOGIN_SUCCEEDED, AuditOutcome.SUCCEEDED,
                null, null, NOW, new CorrelationId("jsonb-empty"), AuditPayload.empty());

        outbox.saveAndFlush(AuditOutbox.pending(
                event,
                AuditIdempotencyKey.forSession(
                        event.action(), new SessionIdentity("subject-1", "jti-1", NOW)),
                NOW));
        entityManager.clear();

        Object payloadType = entityManager
                .createNativeQuery("select jsonb_typeof(payload) from audit_outbox where event_id = :eventId")
                .setParameter("eventId", eventId)
                .getSingleResult();

        assertThat(payloadType).isEqualTo("object");
        assertThat(outbox.findByEventId(eventId).orElseThrow().asEvent().payload().isEmpty()).isTrue();
    }
}

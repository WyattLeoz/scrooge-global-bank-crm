package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.engagementoutreach.domain.attempt.AttemptSource;
import com.scrooge.crm.engagementoutreach.domain.attempt.CallbackStatus;
import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.ContactAttempt;
import com.scrooge.crm.engagementoutreach.domain.attempt.ContactAttemptRepository;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallback;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallbackRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosure;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosureRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.event.DeliveryState;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEvent;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEventRepository;
import com.scrooge.crm.engagementoutreach.domain.event.EventDelivery;
import com.scrooge.crm.engagementoutreach.domain.event.EventDeliveryRepository;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every entity survives a save and a reload from a cleared persistence context, with no client
 * row behind it; the queries keep to one legal entity, counting the previous release's rows
 * (no legal entity) as the configured one; and the schema's check constraints reject rows the
 * domain must never write. Each test rolls back.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class RepositoryRoundTripIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    /** Truncated to microseconds, which is all TIMESTAMPTZ keeps. */
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
    private static final String MAYA = "a1111111-1111-4111-8111-111111111111";
    private static final String SG = "sg";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ClientClosureRepository closures;
    @Autowired
    private ContactAttemptRepository attempts;
    @Autowired
    private ScheduledCallbackRepository callbacks;
    @Autowired
    private DomainEventRepository events;
    @Autowired
    private EventDeliveryRepository deliveries;

    @Nested
    class RoundTrip {

        @Test
        void clientClosure() {
            UUID clientId = UUID.randomUUID();
            UUID closureId = UUID.randomUUID();
            closures.saveAndFlush(new ClientClosure(closureId, clientId, SG, ClosureReason.DO_NOT_CONTACT, MAYA, NOW,
                    null));
            entityManager.clear();

            ClientClosure loaded = closures.findById(closureId).orElseThrow();

            assertThat(loaded.getClientId()).isEqualTo(clientId);
            assertThat(loaded.getLegalEntityId()).isEqualTo(SG);
            assertThat(loaded.getReason()).isEqualTo(ClosureReason.DO_NOT_CONTACT);
            assertThat(loaded.getClosedAt()).isEqualTo(NOW);
            assertThat(loaded.getReopenedAt()).isNull();
        }

        @Test
        void contactAttemptWithOverrideCodes() {
            UUID clientId = UUID.randomUUID();
            UUID attemptId = UUID.randomUUID();
            attempts.saveAndFlush(new ContactAttempt(attemptId, clientId, SG, MAYA, Direction.OUTBOUND,
                    Channel.PHONE, Purpose.RELATIONSHIP, Outcome.INTERESTED, 240, "Wants the 12-month rate in writing",
                    null, NOW.minus(Duration.ofHours(2)), NOW, MAYA, List.of("ROLLING_LIMIT"), "key-1",
                    AttemptSource.AGENT));
            entityManager.clear();

            ContactAttempt loaded = attempts.findById(attemptId).orElseThrow();

            assertThat(loaded.getLegalEntityId()).isEqualTo(SG);
            assertThat(loaded.getOutcome()).isEqualTo(Outcome.INTERESTED);
            assertThat(loaded.getDurationSec()).isEqualTo(240);
            assertThat(loaded.getOccurredAt()).isEqualTo(NOW.minus(Duration.ofHours(2)));
            assertThat(loaded.getRuleOverrideCodes()).containsExactly("ROLLING_LIMIT");
            assertThat(loaded.getSource()).isEqualTo(AttemptSource.AGENT);
            assertThat(attempts.findByRecordedByAndIdempotencyKey(MAYA, "key-1")).isPresent();
        }

        @Test
        void scheduledCallback() {
            UUID clientId = UUID.randomUUID();
            UUID attemptId = savedCallbackAttempt(clientId);
            UUID callbackId = UUID.randomUUID();
            callbacks.saveAndFlush(new ScheduledCallback(callbackId, clientId, SG, MAYA, NOW.plus(Duration.ofDays(1)),
                    attemptId));
            entityManager.clear();

            ScheduledCallback loaded = callbacks.findById(callbackId).orElseThrow();

            assertThat(loaded.getSourceAttemptId()).isEqualTo(attemptId);
            assertThat(loaded.getLegalEntityId()).isEqualTo(SG);
            assertThat(loaded.getStatus()).isEqualTo(CallbackStatus.OPEN);
            assertThat(loaded.getDueAt()).isEqualTo(NOW.plus(Duration.ofDays(1)));
        }

        @Test
        void domainEventAndDelivery() {
            UUID eventId = UUID.randomUUID();
            JsonNode payload = JSON.readTree("{\"attemptId\":\"" + UUID.randomUUID() + "\",\"outcome\":\"INTERESTED\"}");
            events.saveAndFlush(new DomainEvent(eventId, "ATTEMPT_LOGGED", 1, UUID.randomUUID(), MAYA, "corr-1", NOW,
                    payload));
            var deliveryId = new EventDelivery.Id(eventId, "SHARED_AUDIT");
            deliveries.saveAndFlush(new EventDelivery(deliveryId, NOW));
            entityManager.clear();

            DomainEvent event = events.findById(eventId).orElseThrow();
            EventDelivery delivery = deliveries.findById(deliveryId).orElseThrow();

            assertThat(event.getEventType()).isEqualTo("ATTEMPT_LOGGED");
            assertThat(event.getEventVersion()).isEqualTo(1);
            assertThat(event.getPayload()).isEqualTo(payload);
            assertThat(delivery.getState()).isEqualTo(DeliveryState.PENDING);
            assertThat(delivery.getAttempts()).isZero();
        }
    }

    @Nested
    class OneLegalEntity {

        private final UUID client = UUID.randomUUID();

        @Test
        void attemptQueriesCountThisEntityAndThePreviousReleasesRowsOnly() {
            Instant oldRow = NOW.minus(Duration.ofDays(3));
            attempts.saveAndFlush(attempt(client, SG, Direction.OUTBOUND, Outcome.NOT_INTERESTED,
                    NOW.minus(Duration.ofDays(1))));
            legacyAttempt(client, oldRow, "NOT_INTERESTED");
            attempts.saveAndFlush(attempt(client, "hk", Direction.OUTBOUND, Outcome.NOT_INTERESTED, NOW));
            attempts.saveAndFlush(attempt(client, SG, Direction.INBOUND, Outcome.CONNECTED, NOW));

            assertThat(attempts.occurredSince(client, Direction.OUTBOUND, NOW.minus(Duration.ofDays(30)), SG))
                    .containsExactly(oldRow, NOW.minus(Duration.ofDays(1)));
            assertThat(attempts.lastOccurredAt(client, Outcome.NOT_INTERESTED, SG)).isEqualTo(NOW.minus(Duration.ofDays(1)));
            assertThat(attempts.lastOccurredAt(client, Outcome.NOT_INTERESTED, "hk")).isEqualTo(NOW);
            assertThat(attempts.lastOccurredAt(UUID.randomUUID(), Outcome.NOT_INTERESTED, SG)).isNull();
            assertThat(attempts.lastOccurredAt(client, Outcome.DO_NOT_CONTACT, SG)).isNull();
            assertThat(attempts.countClientsContactedSince(MAYA, Direction.OUTBOUND, NOW.minus(Duration.ofDays(30)), SG))
                    .isEqualTo(1);
            assertThat(attempts.countClientsContactedSince(MAYA, Direction.OUTBOUND, NOW.minus(Duration.ofHours(1)), SG))
                    .isZero();
        }

        @Test
        void callbackQueriesKeepToTheEntity() {
            jdbc.update("""
                    INSERT INTO scheduled_callback (callback_id, client_id, agent_id, due_at, source_attempt_id, status)
                    VALUES (?, ?, ?, ?, ?, 'OPEN')""", UUID.randomUUID(), client, MAYA,
                    Timestamp.from(NOW.plus(Duration.ofHours(1))), savedCallbackAttempt(client));
            UUID sg = UUID.randomUUID();
            callbacks.saveAndFlush(new ScheduledCallback(UUID.randomUUID(), sg, SG, MAYA, NOW.plus(Duration.ofHours(2)),
                    savedCallbackAttempt(sg)));
            UUID hk = UUID.randomUUID();
            callbacks.saveAndFlush(new ScheduledCallback(UUID.randomUUID(), hk, "hk", MAYA, NOW,
                    savedCallbackAttempt(hk)));

            assertThat(callbacks.findOpen(client, SG)).isPresent();
            assertThat(callbacks.findOpen(hk, SG)).isEmpty();
            assertThat(callbacks.findOpen(hk, "hk")).isPresent();
            assertThat(callbacks.findDueBefore(MAYA, CallbackStatus.OPEN, NOW.plus(Duration.ofDays(1)), SG,
                    PageRequest.of(0, 10))).extracting(ScheduledCallback::getClientId).containsExactly(client, sg);
            assertThat(callbacks.findDueBefore(MAYA, CallbackStatus.OPEN, NOW.plus(Duration.ofDays(1)), SG,
                    PageRequest.of(0, 1))).extracting(ScheduledCallback::getClientId).containsExactly(client);
            assertThat(callbacks.countDueBefore(MAYA, CallbackStatus.OPEN, NOW.plus(Duration.ofDays(1)), SG))
                    .isEqualTo(2);
            assertThat(callbacks.countDueBefore(MAYA, CallbackStatus.OPEN, NOW.plus(Duration.ofMinutes(90)), SG))
                    .isEqualTo(1);
        }

        @Test
        void closureQueriesKeepToTheEntity() {
            jdbc.update("""
                    INSERT INTO client_closure (closure_id, client_id, reason, closed_by, closed_at)
                    VALUES (?, ?, 'DECEASED', ?, ?)""", UUID.randomUUID(), client, MAYA, Timestamp.from(NOW));
            UUID hk = UUID.randomUUID();
            closures.saveAndFlush(new ClientClosure(UUID.randomUUID(), hk, "hk", ClosureReason.DO_NOT_CONTACT, MAYA, NOW,
                    null));

            assertThat(closures.findOpen(client, SG)).get().extracting(ClientClosure::getReason)
                    .isEqualTo(ClosureReason.DECEASED);
            assertThat(closures.findOpen(hk, SG)).isEmpty();
            assertThat(closures.findOpen(hk, "hk")).isPresent();
        }

        private void legacyAttempt(UUID clientId, Instant occurredAt, String outcome) {
            jdbc.update("""
                    INSERT INTO contact_attempt (attempt_id, client_id, agent_id, direction, channel, purpose, outcome,
                        occurred_at, recorded_at, recorded_by, idempotency_key, source)
                    VALUES (?, ?, ?, 'OUTBOUND', 'PHONE', 'RELATIONSHIP', ?, ?, ?, ?, ?, 'AGENT')""",
                    UUID.randomUUID(), clientId, MAYA, outcome, Timestamp.from(occurredAt), Timestamp.from(occurredAt),
                    MAYA, UUID.randomUUID().toString());
        }
    }

    @Nested
    class CheckConstraints {

        @Test
        void callbackOutcomeNeedsCallbackTime() {
            assertRejected(() -> attempts.saveAndFlush(attempt(UUID.randomUUID(), Direction.OUTBOUND, Channel.PHONE,
                    Purpose.RELATIONSHIP, Outcome.CALLBACK_REQUESTED, null)), "ck_attempt_callback");
        }

        @Test
        void branchVisitCannotBeNoAnswer() {
            assertRejected(() -> attempts.saveAndFlush(attempt(UUID.randomUUID(), Direction.OUTBOUND, Channel.BRANCH,
                    Purpose.RELATIONSHIP, Outcome.NO_ANSWER, null)), "ck_attempt_branch");
        }

        @Test
        void inboundContactCannotBeNoAnswer() {
            assertRejected(() -> attempts.saveAndFlush(attempt(UUID.randomUUID(), Direction.INBOUND, Channel.PHONE,
                    Purpose.SERVICE, Outcome.NO_ANSWER, null)), "ck_attempt_inbound");
        }

        @Test
        void aCampaignContactCannotBeWrittenAnyMore() {
            // campaign_id is never set now, so the old rule refuses every new CAMPAIGN row.
            assertRejected(() -> attempts.saveAndFlush(attempt(UUID.randomUUID(), Direction.OUTBOUND, Channel.PHONE,
                    Purpose.CAMPAIGN, Outcome.CONNECTED, null)), "ck_attempt_campaign");
        }

        @Test
        void clientHasAtMostOneOpenClosure() {
            UUID clientId = UUID.randomUUID();
            closures.saveAndFlush(new ClientClosure(UUID.randomUUID(), clientId, SG, ClosureReason.DECEASED, MAYA, NOW,
                    null));

            assertRejected(() -> closures.saveAndFlush(new ClientClosure(UUID.randomUUID(), clientId, SG,
                    ClosureReason.DO_NOT_CONTACT, MAYA, NOW, null)), "uq_closure_open");
        }

        @Test
        void clientHasAtMostOneOpenCallback() {
            UUID clientId = UUID.randomUUID();
            callbacks.saveAndFlush(new ScheduledCallback(UUID.randomUUID(), clientId, SG, MAYA, NOW,
                    savedCallbackAttempt(clientId)));

            assertRejected(() -> callbacks.saveAndFlush(new ScheduledCallback(UUID.randomUUID(), clientId, SG, MAYA,
                    NOW, savedCallbackAttempt(clientId))), "uq_callback_one_open");
        }
    }

    private static void assertRejected(Runnable save, String constraint) {
        assertThatThrownBy(save::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause().hasMessageContaining(constraint);
    }

    private UUID savedCallbackAttempt(UUID clientId) {
        ContactAttempt attempt = attempt(clientId, Direction.OUTBOUND, Channel.PHONE, Purpose.RELATIONSHIP,
                Outcome.CALLBACK_REQUESTED, NOW.plus(Duration.ofDays(1)));
        attempts.saveAndFlush(attempt);
        return attempt.getAttemptId();
    }

    private static ContactAttempt attempt(UUID clientId, Direction direction, Channel channel, Purpose purpose,
            Outcome outcome, Instant callbackAt) {
        return new ContactAttempt(UUID.randomUUID(), clientId, SG, MAYA, direction, channel, purpose, outcome, null,
                null, callbackAt, NOW, NOW, MAYA, List.of(), UUID.randomUUID().toString(), AttemptSource.AGENT);
    }

    private static ContactAttempt attempt(UUID clientId, String entity, Direction direction, Outcome outcome,
            Instant occurredAt) {
        Purpose purpose = direction == Direction.INBOUND ? Purpose.SERVICE : Purpose.RELATIONSHIP;
        return new ContactAttempt(UUID.randomUUID(), clientId, entity, MAYA, direction, Channel.PHONE, purpose,
                outcome, null, null, null, occurredAt, occurredAt, MAYA, List.of(), UUID.randomUUID().toString(),
                AttemptSource.AGENT);
    }
}

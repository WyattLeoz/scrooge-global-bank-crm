package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.usermanagement.domain.AuditAction;
import com.scrooge.crm.usermanagement.domain.AuditAppendConflictException;
import com.scrooge.crm.usermanagement.domain.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.AuditChange;
import com.scrooge.crm.usermanagement.domain.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.AuditEvent;
import com.scrooge.crm.usermanagement.domain.AuditField;
import com.scrooge.crm.usermanagement.domain.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.AuditOutboxStatus;
import com.scrooge.crm.usermanagement.domain.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.AuditPayload;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.CrmUser;
import com.scrooge.crm.usermanagement.domain.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.Role;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Proves the audit append is genuinely transactional against real PostgreSQL.
 *
 * <p>This is the evidence half of the requirement that a successful mutation cannot commit
 * without its pending audit record. Four things can only be shown here and not in a unit
 * test: that {@code uq_audit_outbox_idempotency_key} actually rejects a second record for
 * one operation, that a rolled-back business transaction leaves no audit row, that a failed
 * outbox insert takes the business change down with it, and that the two transaction
 * propagations behave as annotated - a hand-constructed service has no proxy, so
 * {@code MANDATORY} and {@code REQUIRES_NEW} are inert in {@code AuditAppendServiceTest}.
 *
 * <p>No audit destination is involved. This exercises the delivery journal only; the final
 * store and its adapter are a later work item, so nothing here is evidence about DynamoDB.
 *
 * <p>Tests that must observe a <b>commit</b> drive their own {@link TransactionTemplate} and
 * are deliberately not {@code @Transactional}: a test-managed transaction rolls back at the
 * end, which is the opposite of what a commit assertion needs. Because those tests leave
 * rows behind in a container shared across the class, assertions are scoped by idempotency
 * key or event ID and never to a global row count.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(AuditAppendIT.TestSecurityConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class AuditAppendIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant NOW = Instant.parse("2026-09-12T02:00:00Z");

    private final AuditAppendService appendService;
    private final AuditOutboxRepository outbox;
    private final CrmUserRepository users;
    private final TransactionTemplate transactions;

    AuditAppendIT(
            AuditAppendService appendService,
            AuditOutboxRepository outbox,
            CrmUserRepository users,
            PlatformTransactionManager transactionManager) {
        this.appendService = appendService;
        this.outbox = outbox;
        this.users = users;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestSecurityConfiguration {

        @Bean
        JwtDecoder jwtDecoder() {
            return token -> {
                throw new UnsupportedOperationException("JWT decoding is outside this transactional test");
            };
        }
    }

    /**
     * A committed agent to act on.
     *
     * <p>{@code actor_user_id} and {@code target_user_id} are foreign keys to
     * {@code crm_user}, so a non-null actor or target needs a real row. The email is unique
     * per call because {@code uq_crm_user_email_normalized} is global and unfiltered and the
     * committing tests here leave their rows behind.
     */
    private CrmUser committedAgent() {
        UUID id = UUID.randomUUID();
        return transactions.execute(status -> users.save(CrmUser.invite(
                id, "Ada", "Lovelace", "ada-" + id + "@example.test", Role.AGENT, NOW)));
    }

    private static AuditIdempotencyKey freshKey() {
        return AuditIdempotencyKey.forRequest(AuditAction.USER_PROFILE_UPDATED, "request-" + UUID.randomUUID());
    }

    private static AuditPayload rename(String fromFirstName, String toFirstName) {
        return AuditPayload.of(AuditChangeSet.of(
                new AuditChange(AuditField.FIRST_NAME, fromFirstName, toFirstName)));
    }

    /** A record built without the service, for the constraint test that must bypass it. */
    private static AuditEvent event(AuditIdempotencyKey key) {
        return AuditEvent.of(UUID.randomUUID(), AuditAction.USER_PROFILE_UPDATED,
                AuditOutcome.SUCCEEDED, null, null, NOW, new CorrelationId("dup-" + key.hashCode()),
                rename("Ada", "Grace"));
    }

    @Test
    void aBusinessChangeAndItsPendingAuditRecordCommitTogether() {
        CrmUser agent = committedAgent();
        AuditIdempotencyKey key = freshKey();

        transactions.executeWithoutResult(status -> {
            CrmUser managed = users.findById(agent.id()).orElseThrow();
            managed.renameTo("Grace", "Hopper", NOW);
            users.saveAndFlush(managed);
            appendService.append(key, AuditAction.USER_PROFILE_UPDATED, AuditOutcome.SUCCEEDED,
                    agent.id(), agent.id(), CorrelationId.fresh(), rename("Ada", "Grace"));
        });

        assertThat(users.findById(agent.id()).orElseThrow().firstName()).isEqualTo("Grace");
        AuditOutbox appended = outbox.findByIdempotencyKey(key.value()).orElseThrow();
        assertThat(appended.status()).isEqualTo(AuditOutboxStatus.PENDING);
        assertThat(appended.targetUserId()).isEqualTo(agent.id());
    }

    @Test
    void aRolledBackBusinessTransactionLeavesNoAuditRecord() {
        CrmUser agent = committedAgent();
        AuditIdempotencyKey key = freshKey();

        transactions.executeWithoutResult(status -> {
            CrmUser managed = users.findById(agent.id()).orElseThrow();
            managed.renameTo("Grace", "Hopper", NOW);
            users.saveAndFlush(managed);
            appendService.append(key, AuditAction.USER_PROFILE_UPDATED, AuditOutcome.SUCCEEDED,
                    agent.id(), agent.id(), CorrelationId.fresh(), rename("Ada", "Grace"));
            status.setRollbackOnly();
        });

        // Neither half survives. The audit row is not an independent side effect.
        assertThat(users.findById(agent.id()).orElseThrow().firstName()).isEqualTo("Ada");
        assertThat(outbox.findByIdempotencyKey(key.value())).isEmpty();
    }

    @Test
    void anAuditInsertThatViolatesTheDatabaseLeavesTheBusinessChangeUncommitted() {
        CrmUser agent = committedAgent();
        AuditIdempotencyKey key = freshKey();
        // A target that exists in no crm_user row, so the append trips
        // fk_audit_outbox_target. This is the spec's injected local outbox-insert failure,
        // injected through the real schema rather than by mocking the repository.
        UUID absentTarget = UUID.randomUUID();

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            CrmUser managed = users.findById(agent.id()).orElseThrow();
            managed.renameTo("Grace", "Hopper", NOW);
            users.saveAndFlush(managed);
            appendService.append(key, AuditAction.USER_PROFILE_UPDATED, AuditOutcome.SUCCEEDED,
                    agent.id(), absentTarget, CorrelationId.fresh(), rename("Ada", "Grace"));
        })).isInstanceOf(DataIntegrityViolationException.class);

        // The service could not durably accept an auditable operation, so the business change
        // does not commit. A pre-commit failure, not reversal of a committed operation.
        assertThat(users.findById(agent.id()).orElseThrow().firstName()).isEqualTo("Ada");
        assertThat(outbox.findByIdempotencyKey(key.value())).isEmpty();
    }

    @Test
    void aConflictingAppendLeavesTheBusinessChangeUncommitted() {
        CrmUser agent = committedAgent();
        AuditIdempotencyKey key = freshKey();

        transactions.executeWithoutResult(status ->
                appendService.append(key, AuditAction.USER_PROFILE_UPDATED, AuditOutcome.SUCCEEDED,
                        agent.id(), agent.id(), CorrelationId.fresh(), rename("Ada", "Grace")));
        UUID originalEventId = outbox.findByIdempotencyKey(key.value()).orElseThrow().eventId();

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            CrmUser managed = users.findById(agent.id()).orElseThrow();
            managed.renameTo("Katherine", "Johnson", NOW);
            users.saveAndFlush(managed);
            // Same key, different content: the caller reused an Idempotency-Key for another
            // operation. Replacing the recorded event is exactly what must never happen.
            appendService.append(key, AuditAction.USER_PROFILE_UPDATED, AuditOutcome.SUCCEEDED,
                    agent.id(), agent.id(), CorrelationId.fresh(), rename("Ada", "Katherine"));
        })).isInstanceOf(AuditAppendConflictException.class);

        assertThat(users.findById(agent.id()).orElseThrow().firstName()).isEqualTo("Ada");
        assertThat(outbox.findByIdempotencyKey(key.value()).orElseThrow().eventId())
                .isEqualTo(originalEventId);
    }

    @Test
    void aRetryUnderTheSameKeyReturnsTheExistingRowAndInsertsNoSecondRow() {
        CrmUser agent = committedAgent();
        AuditIdempotencyKey key = freshKey();

        UUID firstEventId = transactions.execute(status ->
                appendService.append(key, AuditAction.USER_PROFILE_UPDATED, AuditOutcome.SUCCEEDED,
                        agent.id(), agent.id(), CorrelationId.fresh(), rename("Ada", "Grace")).eventId());

        // A fresh correlation ID and a later clock reading, as a genuine replay would have.
        UUID retriedEventId = transactions.execute(status ->
                appendService.append(key, AuditAction.USER_PROFILE_UPDATED, AuditOutcome.SUCCEEDED,
                        agent.id(), agent.id(), CorrelationId.fresh(), rename("Ada", "Grace")).eventId());

        assertThat(retriedEventId).isEqualTo(firstEventId);
        assertThat(outbox.findByEventId(firstEventId)).isPresent();
    }

    @Test
    void aRetryMatchesEvenThoughPostgresReorderedTheStoredPayload() {
        CrmUser agent = committedAgent();
        AuditIdempotencyKey key = freshKey();
        // Several fields, so PostgreSQL's jsonb normalisation demonstrably rewrites the key
        // order and separators. A payload comparison against the stored column would refuse
        // this replay; the digest comparison does not read it.
        AuditPayload multiField = AuditPayload.of(AuditChangeSet.of(
                new AuditChange(AuditField.FIRST_NAME, "Ada", "Grace"),
                new AuditChange(AuditField.LAST_NAME, "Lovelace", "Hopper"),
                new AuditChange(AuditField.ACCOUNT_STATUS, "PENDING", "ACTIVE")));

        UUID firstEventId = transactions.execute(status ->
                appendService.append(key, AuditAction.USER_PROFILE_UPDATED, AuditOutcome.SUCCEEDED,
                        agent.id(), agent.id(), CorrelationId.fresh(), multiField).eventId());

        AuditOutbox reloaded = outbox.findByEventId(firstEventId).orElseThrow();
        assertThat(reloaded.asEvent().payload().json()).isNotEqualTo(multiField.json());

        UUID retriedEventId = transactions.execute(status ->
                appendService.append(key, AuditAction.USER_PROFILE_UPDATED, AuditOutcome.SUCCEEDED,
                        agent.id(), agent.id(), CorrelationId.fresh(), multiField).eventId());

        assertThat(retriedEventId).isEqualTo(firstEventId);
    }

    @Test
    void aDuplicateInsertTripsTheIdempotencyKeyUniqueConstraint() {
        AuditIdempotencyKey key = freshKey();

        // Deliberately bypasses the service to test the constraint itself. The service's
        // pre-check would converge instead, so this is the only place the database-level
        // guarantee is exercised - and it is the guarantee the concurrent-first-attempt race
        // relies on, since no lock mode can prevent that race.
        transactions.executeWithoutResult(status ->
                outbox.saveAndFlush(AuditOutbox.pending(event(key), key, NOW)));

        assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
                outbox.saveAndFlush(AuditOutbox.pending(event(key), key, NOW))))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aDeniedOutcomeSurvivesTheRollbackOfTheTransactionThatObservedIt() {
        CrmUser agent = committedAgent();
        AuditIdempotencyKey key = AuditIdempotencyKey.forRequest(
                AuditAction.USER_DISABLED, "denied-" + UUID.randomUUID());

        transactions.executeWithoutResult(status -> {
            appendService.appendWithoutBusinessChange(key, AuditAction.USER_DISABLED,
                    AuditOutcome.DENIED, agent.id(), agent.id(), CorrelationId.fresh(),
                    AuditPayload.of(AuditChangeSet.of(
                            AuditChange.set(AuditField.DENIAL_REASON, "NOT_PERMITTED"))));
            status.setRollbackOnly();
        });

        // A denial discovered inside a transaction that then rolls back must still be
        // recorded, which is why this path uses a separate transaction rather than joining.
        AuditOutbox denial = outbox.findByIdempotencyKey(key.value()).orElseThrow();
        assertThat(denial.outcome()).isEqualTo(AuditOutcome.DENIED);
        assertThat(denial.status()).isEqualTo(AuditOutboxStatus.PENDING);
    }

    @Test
    void appendRefusesToRunWithoutABusinessTransaction() {
        CrmUser agent = committedAgent();

        // No TransactionTemplate and no @Transactional, so MANDATORY has nothing to join.
        // This is the only proof the annotation is live: without a proxy it does nothing.
        assertThatThrownBy(() -> appendService.append(freshKey(), AuditAction.USER_PROFILE_UPDATED,
                AuditOutcome.SUCCEEDED, agent.id(), agent.id(), CorrelationId.fresh(),
                rename("Ada", "Grace")))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void anAppendedRecordIsImmediatelyVisibleToTheDispatchQuery() {
        CrmUser agent = committedAgent();
        AuditIdempotencyKey key = freshKey();

        UUID eventId = transactions.execute(status ->
                appendService.append(key, AuditAction.USER_PROFILE_UPDATED, AuditOutcome.SUCCEEDED,
                        agent.id(), agent.id(), CorrelationId.fresh(), rename("Ada", "Grace")).eventId());

        // nextAttemptAt is the occurrence time, so the row is dispatchable the instant its
        // transaction commits rather than after a first backoff. The cutoff is the record's
        // own eligibility time, which also pins the boundary as inclusive.
        Instant eligibleAt = outbox.findByEventId(eventId).orElseThrow().nextAttemptAt();
        List<AuditOutbox> dispatchable = transactions.execute(status ->
                outbox.lockDispatchableBatch(eligibleAt, 50));

        assertThat(dispatchable).extracting(AuditOutbox::eventId).contains(eventId);
    }
}

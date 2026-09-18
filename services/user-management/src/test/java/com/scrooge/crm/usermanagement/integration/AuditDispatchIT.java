package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchResult;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditEventNotFoundException;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxClaimService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditRedriveService;
import com.scrooge.crm.usermanagement.domain.audit.AuditSettlement;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.InMemoryAuditPort;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The audit dispatcher against real PostgreSQL: delivery, retry exhaustion, the two crash
 * windows, stale-claim ownership and redrive.
 *
 * <p><b>The final store is {@link InMemoryAuditPort}.</b> This is evidence about the delivery
 * journal - claim tokens, attempt accounting, row state and the transactions around them - not
 * about DynamoDB. A "crash" is staged by claiming, or claiming and delivering, without settling,
 * which leaves exactly the committed state a killed dispatcher would.
 *
 * <p>Every test starts from an empty outbox, an empty store and the clock at {@code START}, so
 * a record one test leaves behind can never be dispatched by the next.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(AuditDispatchTestConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class AuditDispatchIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private final AuditDispatchService dispatch;
    private final AuditOutboxClaimService claims;
    private final AuditRedriveService redrive;
    private final AuditAppendService appendService;
    private final AuditOutboxRepository outbox;
    private final CrmUserRepository users;
    private final InMemoryAuditPort store;
    private final AdvancingClock clock;
    private final AuditDispatchPolicy policy;
    private final TransactionTemplate transactions;

    AuditDispatchIT(
            AuditDispatchService dispatch,
            AuditOutboxClaimService claims,
            AuditRedriveService redrive,
            AuditAppendService appendService,
            AuditOutboxRepository outbox,
            CrmUserRepository users,
            InMemoryAuditPort store,
            AdvancingClock clock,
            AuditDispatchPolicy policy,
            PlatformTransactionManager transactionManager) {
        this.dispatch = dispatch;
        this.claims = claims;
        this.redrive = redrive;
        this.appendService = appendService;
        this.outbox = outbox;
        this.users = users;
        this.store = store;
        this.clock = clock;
        this.policy = policy;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void startClean() {
        outbox.deleteAll();
        store.clear();
        clock.reset(START);
    }

    /** A committed agent, renamed in the same transaction that appends its audit event. */
    private record RenamedAgent(UUID userId, AuditOutbox auditRecord) {
    }

    private RenamedAgent renamedAgent() {
        UUID id = UUID.randomUUID();
        transactions.executeWithoutResult(status -> users.save(CrmUser.invite(
                id, "Ada", "Lovelace", "ada-" + id + "@example.test", Role.AGENT, START)));
        AuditOutbox record = transactions.execute(status -> {
            CrmUser managed = users.findById(id).orElseThrow();
            managed.renameTo("Grace", "Hopper", clock.instant());
            users.saveAndFlush(managed);
            return appendService.append(freshKey(), AuditAction.USER_PROFILE_UPDATED, AuditOutcome.SUCCEEDED,
                    id, id, CorrelationId.fresh(), AuditPayload.empty());
        });
        return new RenamedAgent(id, record);
    }

    /** A system event with no actor or target, which needs no crm_user row. */
    private AuditOutbox appended() {
        return transactions.execute(status -> appendService.append(freshKey(), AuditAction.USER_PROFILE_UPDATED,
                AuditOutcome.SUCCEEDED, null, null, CorrelationId.fresh(), AuditPayload.empty()));
    }

    private static AuditIdempotencyKey freshKey() {
        return AuditIdempotencyKey.forRequest(AuditAction.USER_PROFILE_UPDATED, "request-" + UUID.randomUUID());
    }

    private AuditOutbox reloaded(AuditOutbox record) {
        return outbox.findByEventId(record.eventId()).orElseThrow();
    }

    /**
     * Spends all three attempts against an unavailable store, advancing past each backoff:
     * 30 s after the first attempt, then 60 s after the second.
     */
    private void exhaustAttempts() {
        store.makeUnavailable();
        dispatch.dispatchBatch();
        clock.advance(Duration.ofSeconds(30));
        dispatch.dispatchBatch();
        clock.advance(Duration.ofSeconds(60));
        dispatch.dispatchBatch();
    }

    /** A committed user to act as a redrive actor, with no audit event of its own. */
    private UUID committedUser() {
        UUID id = UUID.randomUUID();
        transactions.executeWithoutResult(status -> users.save(CrmUser.invite(
                id, "Ada", "Lovelace", "ada-" + id + "@example.test", Role.ADMIN, START)));
        return id;
    }

    @Test
    void anEventIsMarkedDeliveredOnlyOnceTheStoreHasAcceptedIt() {
        RenamedAgent agent = renamedAgent();
        assertThat(reloaded(agent.auditRecord()).status()).isEqualTo(AuditOutboxStatus.PENDING);
        assertThat(store.storedEvent(agent.auditRecord().eventId())).isEmpty();

        AuditDispatchResult result = dispatch.dispatchBatch();

        assertThat(result.settled(AuditSettlement.DELIVERED)).isEqualTo(1);
        AuditOutbox delivered = reloaded(agent.auditRecord());
        assertThat(delivered.status()).isEqualTo(AuditOutboxStatus.DELIVERED);
        assertThat(delivered.deliveredAt()).isEqualTo(START);
        assertThat(delivered.claimedBy()).isNull();
        assertThat(store.storedEvent(delivered.eventId()).orElseThrow().contentDigest())
                .isEqualTo(delivered.contentDigest());
    }

    @Test
    void anUnavailableStoreFailsTheEventAfterThreeAttemptsWithoutUndoingTheBusinessChange() {
        RenamedAgent agent = renamedAgent();
        store.makeUnavailable();

        dispatch.dispatchBatch();
        AuditOutbox afterFirst = reloaded(agent.auditRecord());
        assertThat(afterFirst.status()).isEqualTo(AuditOutboxStatus.PENDING);
        assertThat(afterFirst.attemptCount()).isEqualTo(1);
        assertThat(afterFirst.lastError()).isEqualTo("FINAL_STORE_UNAVAILABLE");
        assertThat(afterFirst.nextAttemptAt()).isEqualTo(START.plusSeconds(30));

        // Backoff is respected: nothing is due yet.
        assertThat(dispatch.dispatchBatch().claimed()).isZero();

        clock.advance(Duration.ofSeconds(30));
        dispatch.dispatchBatch();
        assertThat(reloaded(agent.auditRecord()).attemptCount()).isEqualTo(2);

        clock.advance(Duration.ofSeconds(60));
        AuditDispatchResult third = dispatch.dispatchBatch();
        AuditOutbox failed = reloaded(agent.auditRecord());
        assertThat(failed.status()).isEqualTo(AuditOutboxStatus.FAILED);
        assertThat(failed.attemptCount()).isEqualTo(3);
        assertThat(failed.failedAt()).isNotNull();
        assertThat(third.failedEventIds()).containsExactly(failed.eventId());

        // Retained, never retried automatically, and the committed business change stands.
        clock.advance(Duration.ofHours(1));
        assertThat(dispatch.dispatchBatch().claimed()).isZero();
        assertThat(store.deliveryAttempts()).isEqualTo(3);
        assertThat(users.findById(agent.userId()).orElseThrow().firstName()).isEqualTo("Grace");
    }

    @Test
    void aConflictingFinalRecordFailsTheEventOnTheFirstAttemptAndIsNotReplaced() {
        AuditOutbox record = appended();
        AuditEvent impostor = AuditEvent.of(record.eventId(), AuditAction.USER_PROFILE_UPDATED, AuditOutcome.DENIED,
                null, null, START, CorrelationId.fresh(), AuditPayload.empty());
        store.deliver(impostor);

        AuditDispatchResult result = dispatch.dispatchBatch();

        assertThat(result.settled(AuditSettlement.CONFLICTED)).isEqualTo(1);
        AuditOutbox conflicted = reloaded(record);
        assertThat(conflicted.status()).isEqualTo(AuditOutboxStatus.FAILED);
        assertThat(conflicted.attemptCount()).isEqualTo(1);
        assertThat(conflicted.lastError()).isEqualTo("FINAL_STORE_CONFLICT");
        assertThat(store.storedEvent(record.eventId()).orElseThrow().contentDigest())
                .isEqualTo(impostor.contentDigest());
    }

    @Test
    void aDispatcherThatCrashesBeforeDeliveryHasItsClaimRecoveredAndTheEventStillDelivered() {
        AuditOutbox record = appended();
        assertThat(claims.claimBatch("crashed-dispatcher")).extracting(AuditOutbox::eventId)
                .containsExactly(record.eventId());

        // A live claim is left alone.
        assertThat(dispatch.dispatchBatch().recoveredClaims()).isZero();
        assertThat(reloaded(record).status()).isEqualTo(AuditOutboxStatus.CLAIMED);

        clock.advance(policy.claimTimeout());
        AuditDispatchResult recovery = dispatch.dispatchBatch();
        assertThat(recovery.recoveredClaims()).isEqualTo(1);
        AuditOutbox recovered = reloaded(record);
        assertThat(recovered.status()).isEqualTo(AuditOutboxStatus.PENDING);
        assertThat(recovered.attemptCount()).isEqualTo(1);
        assertThat(recovered.lastError()).isEqualTo("DISPATCHER_CLAIM_EXPIRED");

        clock.advance(Duration.ofSeconds(30));
        dispatch.dispatchBatch();
        AuditOutbox delivered = reloaded(record);
        assertThat(delivered.status()).isEqualTo(AuditOutboxStatus.DELIVERED);
        assertThat(delivered.attemptCount()).isEqualTo(2);
    }

    @Test
    void aDispatcherThatCrashesAfterAcceptanceConvergesOnTheSameFinalRecord() {
        AuditOutbox record = appended();
        List<AuditOutbox> claimed = claims.claimBatch("crashed-dispatcher");
        assertThat(store.deliver(claimed.getFirst().asEvent())).isEqualTo(AuditDeliveryOutcome.ACCEPTED);
        // ...and the dispatcher dies before settling.

        clock.advance(policy.claimTimeout());
        dispatch.dispatchBatch();
        clock.advance(Duration.ofSeconds(30));
        AuditDispatchResult redelivery = dispatch.dispatchBatch();

        assertThat(redelivery.settled(AuditSettlement.DELIVERED)).isEqualTo(1);
        assertThat(reloaded(record).status()).isEqualTo(AuditOutboxStatus.DELIVERED);
        assertThat(store.storedCount()).isEqualTo(1);
        assertThat(store.deliveryAttempts()).isEqualTo(2);
    }

    @Test
    void aSettlementFromADispatcherWhoseClaimWasRecoveredIsIgnored() {
        AuditOutbox record = appended();
        claims.claimBatch("slow-dispatcher");
        clock.advance(policy.claimTimeout());
        claims.recoverStaleClaims();

        assertThat(claims.settle(record.eventId(), "slow-dispatcher", AuditDeliveryOutcome.ACCEPTED))
                .isEqualTo(AuditSettlement.SKIPPED);
        assertThat(reloaded(record).status()).isEqualTo(AuditOutboxStatus.PENDING);
    }

    @Test
    void aFailedEventIsRedrivenAuditedAndThenDelivered() {
        UUID actorId = committedUser();
        AuditOutbox record = appended();
        exhaustAttempts();
        assertThat(reloaded(record).status()).isEqualTo(AuditOutboxStatus.FAILED);
        store.makeAvailable();

        assertThat(redrive.redrive(record.eventId(), actorId, "redrive-1", CorrelationId.fresh())).isTrue();

        AuditOutbox reopened = reloaded(record);
        assertThat(reopened.status()).isEqualTo(AuditOutboxStatus.PENDING);
        assertThat(reopened.attemptCount()).isZero();
        assertThat(reopened.redriveCount()).isEqualTo(1);
        assertThat(reopened.failedAt()).isNull();
        AuditOutbox redriveEvent = outbox.findByIdempotencyKey(
                AuditIdempotencyKey.forRequest(AuditAction.AUDIT_EVENT_REDRIVEN, "redrive-1").value()).orElseThrow();
        assertThat(redriveEvent.action()).isEqualTo(AuditAction.AUDIT_EVENT_REDRIVEN);
        assertThat(redriveEvent.actorUserId()).isEqualTo(actorId);

        // Repeating the redrive is a no-op and audits nothing further.
        assertThat(redrive.redrive(record.eventId(), actorId, "redrive-2", CorrelationId.fresh())).isFalse();
        assertThat(outbox.count()).isEqualTo(2);

        AuditDispatchResult redelivery = dispatch.dispatchBatch();
        assertThat(redelivery.settled(AuditSettlement.DELIVERED)).isEqualTo(2);
        assertThat(reloaded(record).status()).isEqualTo(AuditOutboxStatus.DELIVERED);
        assertThat(store.storedEvent(record.eventId())).isPresent();
    }

    @Test
    void redrivingAnUnknownEventIsNotFound() {
        assertThatThrownBy(() -> redrive.redrive(UUID.randomUUID(), UUID.randomUUID(), "redrive-1",
                CorrelationId.fresh())).isInstanceOf(AuditEventNotFoundException.class);
    }
}

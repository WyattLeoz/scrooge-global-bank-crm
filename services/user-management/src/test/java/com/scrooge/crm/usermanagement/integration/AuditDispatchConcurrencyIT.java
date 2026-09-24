package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxClaimService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.InMemoryAuditPort;
import com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.AdvancingClock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
 * Concurrent dispatchers against real PostgreSQL.
 *
 * <p>The failure this guards against cannot appear single-threaded: with a plain
 * {@code FOR UPDATE}, a second dispatcher <em>blocks</em> behind the first dispatcher's locked
 * batch instead of taking different rows. {@code SKIP LOCKED} in
 * {@code AuditOutboxRepository#lockDispatchableBatch} is the fix, and the first test fails by
 * timing out if it is ever removed.
 *
 * <p>The final store is {@link InMemoryAuditPort}; nothing here is DynamoDB evidence.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(AuditDispatchTestConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class AuditDispatchConcurrencyIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private final AuditDispatchService dispatch;
    private final AuditOutboxClaimService claims;
    private final AuditAppendService appendService;
    private final AuditOutboxRepository outbox;
    private final InMemoryAuditPort store;
    private final AdvancingClock clock;
    private final TransactionTemplate transactions;

    AuditDispatchConcurrencyIT(
            AuditDispatchService dispatch,
            AuditOutboxClaimService claims,
            AuditAppendService appendService,
            AuditOutboxRepository outbox,
            InMemoryAuditPort store,
            AdvancingClock clock,
            PlatformTransactionManager transactionManager) {
        this.dispatch = dispatch;
        this.claims = claims;
        this.appendService = appendService;
        this.outbox = outbox;
        this.store = store;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void startClean() {
        outbox.deleteAll();
        store.clear();
        clock.reset(START);
    }

    private void seed(int count) {
        for (int i = 0; i < count; i++) {
            transactions.executeWithoutResult(status -> appendService.append(
                    AuditIdempotencyKey.forRequest(AuditAction.USER_PROFILE_UPDATED, "request-" + UUID.randomUUID()),
                    AuditAction.USER_PROFILE_UPDATED, AuditOutcome.SUCCEEDED, null, null,
                    CorrelationId.fresh(), AuditPayload.empty()));
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch not released");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    @Test
    void aSecondDispatcherSkipsRowsTheFirstHoldsInsteadOfWaitingForThem() throws Exception {
        seed(10);
        CountDownLatch firstHoldsLocks = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CompletableFuture<List<UUID>> first = CompletableFuture.supplyAsync(() ->
                    transactions.execute(status -> {
                        List<UUID> held = outbox.lockDispatchableBatch(clock.instant(), 4).stream()
                                .map(AuditOutbox::eventId).toList();
                        firstHoldsLocks.countDown();
                        // Keep the transaction, and so the row locks, open until the second dispatcher is done.
                        await(releaseFirst);
                        return held;
                    }), executor);

            try {
                await(firstHoldsLocks);
                // Times out, failing the test, if the claim blocks on the first dispatcher's rows.
                List<UUID> claimedBySecond = CompletableFuture.supplyAsync(
                                () -> claims.claimBatch("second-dispatcher").stream()
                                        .map(AuditOutbox::eventId).toList(), executor)
                        .get(5, TimeUnit.SECONDS);
                releaseFirst.countDown();
                List<UUID> heldByFirst = first.get(10, TimeUnit.SECONDS);

                assertThat(heldByFirst).hasSize(4);
                assertThat(claimedBySecond).hasSize(6).doesNotContainAnyElementsOf(heldByFirst);
            } finally {
                releaseFirst.countDown();
            }
        }
    }

    @Test
    void twoDispatchersDrainingOneBacklogDeliverEachEventExactlyOnce() throws Exception {
        seed(60);
        CountDownLatch startTogether = new CountDownLatch(1);

        Runnable drain = () -> {
            await(startTogether);
            // Bounded: 60 records at a batch size of 25 need at most three batches between them.
            for (int batch = 0; batch < 10 && dispatch.dispatchBatch().claimed() > 0; batch++) {
                // Keep claiming until this dispatcher finds nothing left.
            }
        };
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CompletableFuture<Void> dispatcherA = CompletableFuture.runAsync(drain, executor);
            CompletableFuture<Void> dispatcherB = CompletableFuture.runAsync(drain, executor);
            startTogether.countDown();
            CompletableFuture.allOf(dispatcherA, dispatcherB).get(60, TimeUnit.SECONDS);
        }

        assertThat(outbox.countByStatus(AuditOutboxStatus.DELIVERED)).isEqualTo(60);
        assertThat(store.storedCount()).isEqualTo(60);
        // One delivery per event: a record claimed by both dispatchers would show a 61st attempt.
        assertThat(store.deliveryAttempts()).isEqualTo(60);
    }
}

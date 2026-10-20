package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutboxRepository;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Proves the metadata-only business-event outbox maps its Java {@code String} payload to the
 * PostgreSQL {@code jsonb} column end to end. Docker-dependent.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class BusinessEventOutboxPersistenceIT {

    private static final String ENTITY = "SG-TEST-ENTITY";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    private final BusinessEventOutboxRepository businessEvents;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    @Autowired
    BusinessEventOutboxPersistenceIT(BusinessEventOutboxRepository businessEvents, JdbcTemplate jdbc,
        PlatformTransactionManager transactionManager) {
        this.businessEvents = businessEvents;
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Test
    void persistsMetadataOnlyPayloadAsJsonbAndReadsFluentJson() {
        UUID runId = UUID.randomUUID();
        String payload = "{\"runId\":\"" + runId + "\",\"acceptedCount\":8,\"rejectedCount\":2}";
        BusinessEventOutbox event = new BusinessEventOutbox(
            "TransactionsImported", "ImportRun", runId, ENTITY, payload,
            "transactions-imported:" + runId, Instant.parse("2026-10-08T00:00:00Z"));

        BusinessEventOutbox saved = businessEvents.saveAndFlush(event);

        String persisted = jdbc.queryForObject(
            "SELECT payload->>'runId' FROM business_event_outbox WHERE event_id = ?", String.class, saved.eventId());
        assertThat(persisted).isEqualTo(runId.toString());
        assertThat(jdbc.queryForObject(
            "SELECT payload->>'acceptedCount' FROM business_event_outbox WHERE event_id = ?",
            String.class, saved.eventId())).isEqualTo("8");

        BusinessEventOutbox reloaded = businessEvents.findById(saved.eventId()).orElseThrow();
        assertThat(reloaded.payload()).doesNotContain("amount");
        assertThat(reloaded.deliveryState()).isEqualTo("PENDING");
    }

    @Test
    void pendingBatchIsClaimedByOnlyOneConcurrentDispatcher() throws Exception {
        businessEvents.deleteAll();
        BusinessEventOutbox event = businessEvents.saveAndFlush(new BusinessEventOutbox(
            "TransactionsImported", "ImportRun", UUID.randomUUID(), ENTITY, "{\"acceptedCount\":1}",
            "concurrent-claim:" + UUID.randomUUID(), Instant.parse("2026-10-11T00:00:00Z")));
        CountDownLatch firstHasLock = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> transactions.execute(status -> {
                var claimed = businessEvents.lockPendingBatch(Instant.parse("2026-10-12T00:00:00Z"), 10);
                firstHasLock.countDown();
                try {
                    releaseFirst.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                return claimed;
            }));

            assertThat(firstHasLock.await(5, TimeUnit.SECONDS)).isTrue();
            var second = transactions.execute(status ->
                businessEvents.lockPendingBatch(Instant.parse("2026-10-12T00:00:00Z"), 10));
            assertThat(second).isEmpty();
            releaseFirst.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).extracting(BusinessEventOutbox::eventId)
                .containsExactly(event.eventId());
        }
    }
}

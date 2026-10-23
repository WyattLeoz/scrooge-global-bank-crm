package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.audit.AuditDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.PermanentAuditDeliveryException;
import com.scrooge.crm.clientmanagement.infrastructure.config.AuditDispatchSettings;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * Delivery, retry, exhaustion, permanent-rejection, and redrive behaviour for import audit intent.
 * Proves import audit delivery is independent of the transaction-read and account audit dispatchers.
 */
class ImportAuditOutboxDispatcherTest {

    private static final Instant NOW = Instant.parse("2026-10-11T00:00:00Z");

    private final ImportAuditOutboxRepository repository = Mockito.mock(ImportAuditOutboxRepository.class);
    @SuppressWarnings("unchecked")
    private final AuditDeliveryPort<ImportAuditOutbox> delivery = Mockito.mock(AuditDeliveryPort.class);
    private final AuditDispatchSettings properties =
        new AuditDispatchSettings("SG-TEST-ENTITY", 3, Duration.ofMillis(50), 50);
    private final AuditDeliveryDispatcher<ImportAuditOutbox> dispatcher = new AuditDeliveryDispatcher<>(
        "import audit", "crm.import.audit.dispatch", repository, delivery, properties,
        event -> "Action: " + event.action(), Clock.fixed(NOW, ZoneOffset.UTC), new SimpleMeterRegistry());

    @Test
    void deliversPendingEventsAndMarksThemDelivered() {
        ImportAuditOutbox event = runEvent();
        when(repository.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));

        int dispatched = dispatcher.dispatchPending();

        assertThat(dispatched).isEqualTo(1);
        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.DELIVERED);
        assertThat(event.attempts()).isEqualTo(1);
    }

    @Test
    void retriesTransientFailureWithBackoff() {
        ImportAuditOutbox event = runEvent();
        when(repository.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));
        Mockito.doThrow(new AuditStoreException("owner unavailable")).when(delivery).deliver(any(), any());

        dispatcher.dispatchPending();

        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.PENDING);
        assertThat(event.attempts()).isEqualTo(1);
        assertThat(event.nextAttemptAt()).isEqualTo(NOW.plusMillis(50));
        assertThat(event.lastErrorCategory()).isEqualTo("RETRYABLE_FAILURE");
    }

    @Test
    void retryExhaustionRecordsExactlyTheConfiguredAttempts() {
        ImportAuditOutbox event = runEvent();
        event.attempted();
        event.attempted();
        when(repository.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));
        Mockito.doThrow(new AuditStoreException("owner unavailable")).when(delivery).deliver(any(), any());

        dispatcher.dispatchPending();

        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.FAILED);
        assertThat(event.attempts()).isEqualTo(3);
        assertThat(event.lastErrorCategory()).isEqualTo("RETRY_EXHAUSTED");
    }

    @Test
    void permanentRejectionFailsTheEventWithItsCategory() {
        ImportAuditOutbox event = runEvent();
        when(repository.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));
        Mockito.doThrow(new PermanentAuditDeliveryException("PERMANENT_REJECTION", "rejected"))
            .when(delivery).deliver(any(), any());

        dispatcher.dispatchPending();

        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.FAILED);
        assertThat(event.lastErrorCategory()).isEqualTo("PERMANENT_REJECTION");
    }

    @Test
    void redriveReturnsFailedEventsToPending() {
        ImportAuditOutbox event = runEvent();
        event.failed(NOW, "RETRY_EXHAUSTED");
        when(repository.findByDeliveryStatusOrderByOccurredAtAsc(AccountAuditDeliveryStatus.FAILED))
            .thenReturn(List.of(event));

        int redriven = dispatcher.redriveFailed();

        assertThat(redriven).isEqualTo(1);
        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.PENDING);
        assertThat(event.attempts()).isZero();
        assertThat(event.redriveCount()).isEqualTo(1);
    }

    private static ImportAuditOutbox runEvent() {
        return new ImportAuditOutbox(UUID.randomUUID(), "import-run-1", "corr-1", "SYSTEM", UUID.randomUUID(),
            ImportAuditAction.TRANSACTION_IMPORT_RUN, ImportAuditOutcome.PARTIALLY_SUCCESSFUL, "UNAVAILABLE", NOW);
    }
}

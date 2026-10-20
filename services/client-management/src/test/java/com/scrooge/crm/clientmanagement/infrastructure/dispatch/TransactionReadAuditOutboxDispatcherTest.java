package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.audit.PermanentAuditDeliveryException;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionReadAction;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutcome;
import com.scrooge.crm.clientmanagement.infrastructure.config.TransactionReadAuditProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class TransactionReadAuditOutboxDispatcherTest {

    private static final Instant NOW = Instant.parse("2026-10-10T00:00:00Z");
    private static final UUID CLIENT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID ACCOUNT_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");

    private final TransactionReadAuditOutboxRepository repository =
        Mockito.mock(TransactionReadAuditOutboxRepository.class);
    private final TransactionReadAuditDeliveryPort delivery = Mockito.mock(TransactionReadAuditDeliveryPort.class);
    private final TransactionReadAuditProperties properties =
        new TransactionReadAuditProperties("SG-TEST-ENTITY", 3, Duration.ofMillis(50), 50);
    private final TransactionReadAuditOutboxDispatcher dispatcher = new TransactionReadAuditOutboxDispatcher(
        repository, delivery, properties, Clock.fixed(NOW, ZoneOffset.UTC), new SimpleMeterRegistry()
    );

    @Test
    void deliversPendingEventsAndMarksThemDelivered() {
        TransactionReadAuditOutbox event = event();
        when(repository.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));

        int dispatched = dispatcher.dispatchPendingTransactionReadAuditEvents();

        assertThat(dispatched).isEqualTo(1);
        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.DELIVERED);
        assertThat(event.attempts()).isEqualTo(1);
    }

    @Test
    void retriesTransientFailureWithBackoff() {
        TransactionReadAuditOutbox event = event();
        when(repository.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));
        Mockito.doThrow(new AuditStoreException("owner unavailable")).when(delivery).deliver(any(), any());

        dispatcher.dispatchPendingTransactionReadAuditEvents();

        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.PENDING);
        assertThat(event.attempts()).isEqualTo(1);
        assertThat(event.nextAttemptAt()).isEqualTo(NOW.plusMillis(50));
        assertThat(event.lastErrorCategory()).isEqualTo("RETRYABLE_FAILURE");
    }

    @Test
    void permanentRejectionFailsTheEventWithItsCategory() {
        TransactionReadAuditOutbox event = event();
        when(repository.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));
        Mockito.doThrow(new PermanentAuditDeliveryException("INTEGRITY_CONFLICT", "conflict"))
            .when(delivery).deliver(any(), any());

        dispatcher.dispatchPendingTransactionReadAuditEvents();

        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.FAILED);
        assertThat(event.lastErrorCategory()).isEqualTo("INTEGRITY_CONFLICT");
        assertThat(event.attempts()).isEqualTo(1);
    }

    @Test
    void retryExhaustionRecordsExactlyTheConfiguredAttempts() {
        TransactionReadAuditOutbox event = event();
        event.attempted();
        event.attempted();
        when(repository.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));
        Mockito.doThrow(new AuditStoreException("owner unavailable")).when(delivery).deliver(any(), any());

        dispatcher.dispatchPendingTransactionReadAuditEvents();

        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.FAILED);
        assertThat(event.attempts()).isEqualTo(3);
        assertThat(event.lastErrorCategory()).isEqualTo("RETRY_EXHAUSTED");
    }

    @Test
    void redriveReturnsFailedEventsToPending() {
        TransactionReadAuditOutbox event = event();
        event.failed(NOW, "RETRY_EXHAUSTED");
        when(repository.findByDeliveryStatusOrderByOccurredAtAsc(AccountAuditDeliveryStatus.FAILED))
            .thenReturn(List.of(event));

        int redriven = dispatcher.redriveFailedTransactionReadAuditEvents();

        assertThat(redriven).isEqualTo(1);
        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.PENDING);
        assertThat(event.attempts()).isZero();
        assertThat(event.redriveCount()).isEqualTo(1);
    }

    private static TransactionReadAuditOutbox event() {
        return new TransactionReadAuditOutbox(UUID.randomUUID(), "op-1", "corr-1", "actor-1", CLIENT_ID,
            ACCOUNT_ID, UUID.randomUUID(), "SG-TEST-ENTITY", TransactionReadAction.TRANSACTION_READ,
            TransactionReadAuditOutcome.SUCCEEDED, null, NOW);
    }
}

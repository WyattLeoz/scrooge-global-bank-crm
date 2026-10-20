package com.scrooge.crm.clientmanagement.domain.audit;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionReadAction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionReadIntent;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class TransactionReadAuditRecorderTest {

    private static final Instant NOW = Instant.parse("2026-10-10T00:00:00Z");
    private static final UUID CLIENT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID ACCOUNT_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID TRANSACTION_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");

    private final TransactionReadAuditOutboxRepository outbox = mock(TransactionReadAuditOutboxRepository.class);
    private final TransactionReadAuditRecorder recorder = new TransactionReadAuditRecorder(
        outbox,
        new LegalEntityContext("SG-TEST-ENTITY"),
        Clock.fixed(NOW, ZoneOffset.UTC)
    );

    @Test
    void recordsSanitizedSuccessfulCollectionRead() {
        recorder.record(new TransactionReadIntent("actor-sub", TransactionReadAction.TRANSACTIONS_LISTED,
            TransactionReadAuditOutcome.SUCCEEDED, null, CLIENT_ID, null, null, "corr-1"));

        ArgumentCaptor<TransactionReadAuditOutbox> captor = ArgumentCaptor.forClass(TransactionReadAuditOutbox.class);
        verify(outbox).save(captor.capture());
        TransactionReadAuditOutbox event = captor.getValue();
        assertThat(event.actorId()).isEqualTo("actor-sub");
        assertThat(event.action()).isEqualTo(TransactionReadAction.TRANSACTIONS_LISTED);
        assertThat(event.outcome()).isEqualTo(TransactionReadAuditOutcome.SUCCEEDED);
        assertThat(event.clientId()).isEqualTo(CLIENT_ID);
        assertThat(event.accountId()).isNull();
        assertThat(event.transactionId()).isNull();
        assertThat(event.legalEntityId()).isEqualTo("SG-TEST-ENTITY");
        assertThat(event.reasonCategory()).isNull();
        assertThat(event.correlationId()).isEqualTo("corr-1");
        assertThat(event.occurredAt()).isEqualTo(NOW);
        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.PENDING);
    }

    @Test
    void recordsDeniedDetailReadWithIdentifiersAndReason() {
        recorder.record(new TransactionReadIntent("actor-sub", TransactionReadAction.TRANSACTION_READ,
            TransactionReadAuditOutcome.DENIED, "CLIENT_UNAVAILABLE", CLIENT_ID, ACCOUNT_ID, TRANSACTION_ID, "corr-2"));

        ArgumentCaptor<TransactionReadAuditOutbox> captor = ArgumentCaptor.forClass(TransactionReadAuditOutbox.class);
        verify(outbox).save(captor.capture());
        TransactionReadAuditOutbox event = captor.getValue();
        assertThat(event.accountId()).isEqualTo(ACCOUNT_ID);
        assertThat(event.transactionId()).isEqualTo(TRANSACTION_ID);
        assertThat(event.reasonCategory()).isEqualTo("CLIENT_UNAVAILABLE");
        assertThat(event.outcome()).isEqualTo(TransactionReadAuditOutcome.DENIED);
    }

    @Test
    void recordsAuthorizationFailureAsFailedReadWithAdapterKnownResource() {
        recorder.recordAuthorizationFailure("actor-sub", TransactionReadAction.TRANSACTIONS_LISTED,
            null, ACCOUNT_ID, null, "corr-3");

        ArgumentCaptor<TransactionReadAuditOutbox> captor = ArgumentCaptor.forClass(TransactionReadAuditOutbox.class);
        verify(outbox).save(captor.capture());
        TransactionReadAuditOutbox event = captor.getValue();
        assertThat(event.outcome()).isEqualTo(TransactionReadAuditOutcome.FAILED);
        assertThat(event.reasonCategory()).isEqualTo(TransactionReadAuditRecorder.AUTHORIZATION_UNAVAILABLE);
        assertThat(event.accountId()).isEqualTo(ACCOUNT_ID);
        assertThat(event.clientId()).isNull();
    }

    @Test
    void recordsResourceUnavailableAsDetailDenial() {
        recorder.recordResourceUnavailable("actor-sub", CLIENT_ID, ACCOUNT_ID, TRANSACTION_ID, "corr-4");

        ArgumentCaptor<TransactionReadAuditOutbox> captor = ArgumentCaptor.forClass(TransactionReadAuditOutbox.class);
        verify(outbox).save(captor.capture());
        TransactionReadAuditOutbox event = captor.getValue();
        assertThat(event.action()).isEqualTo(TransactionReadAction.TRANSACTION_READ);
        assertThat(event.outcome()).isEqualTo(TransactionReadAuditOutcome.DENIED);
        assertThat(event.reasonCategory()).isEqualTo(TransactionReadAuditRecorder.RESOURCE_UNAVAILABLE);
        assertThat(event.transactionId()).isEqualTo(TRANSACTION_ID);
    }

    @Test
    void auditPersistenceFailureFailsClosed() {
        doThrow(new IllegalStateException("database unavailable")).when(outbox).save(any());

        assertThatThrownBy(() -> recorder.record(new TransactionReadIntent("actor-sub",
            TransactionReadAction.TRANSACTION_READ, TransactionReadAuditOutcome.SUCCEEDED, null, CLIENT_ID,
            ACCOUNT_ID, TRANSACTION_ID, "corr")))
            .isInstanceOf(DependencyUnavailableException.class);
    }
}

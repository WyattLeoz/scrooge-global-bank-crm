package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.audit.AuditDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.audit.PermanentAuditDeliveryException;
import com.scrooge.crm.clientmanagement.infrastructure.config.AuditDispatchSettings;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Proves account audit delivery: canonical-envelope dispatch under the deployment legal entity,
 * transient retry/backoff, permanent rejection, exact attempt counting on exhaustion, and operator
 * redrive.
 */
class AccountAuditOutboxDispatcherTest {

    private static final Instant NOW = Instant.parse("2026-10-09T00:00:00Z");
    private static final String LEGAL_ENTITY = "SG-TEST-ENTITY";
    private static final UUID CLIENT_ID = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");
    private static final UUID ACCOUNT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private final AccountAuditOutboxRepository accountAudits = mock(AccountAuditOutboxRepository.class);
    @SuppressWarnings("unchecked")
    private final AuditDeliveryPort<AccountAuditOutbox> auditDelivery = mock(AuditDeliveryPort.class);

    private AuditDeliveryDispatcher<AccountAuditOutbox> dispatcher(int maxAttempts) {
        return new AuditDeliveryDispatcher<>(
            "account audit",
            "crm.account.audit.dispatch",
            accountAudits,
            auditDelivery,
            new AuditDispatchSettings(LEGAL_ENTITY, maxAttempts, Duration.ofMillis(50), 50),
            event -> "Action: " + event.action() + ", Account: " + event.accountId(),
            Clock.fixed(NOW, ZoneOffset.UTC),
            new SimpleMeterRegistry()
        );
    }

    @Test
    void deliversPendingAuditEventWithDeploymentLegalEntityAndMarksDelivered() {
        AccountAuditOutbox event = auditEvent();
        when(accountAudits.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));

        int processed = dispatcher(2).dispatchPending();

        assertThat(processed).isEqualTo(1);
        verify(auditDelivery).deliver(event, LEGAL_ENTITY);
        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.DELIVERED);
        assertThat(event.deliveredAt()).isEqualTo(NOW);
        assertThat(event.attempts()).isEqualTo(1);
        verify(accountAudits).save(event);
    }

    @Test
    void transientFailureRetriesWithBackoffAndCountsTheAttempt() {
        AccountAuditOutbox event = auditEvent();
        when(accountAudits.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));
        org.mockito.Mockito.doThrow(new AuditStoreException("temporarily unavailable"))
            .when(auditDelivery).deliver(any(), any());

        dispatcher(5).dispatchPending();

        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.PENDING);
        assertThat(event.attempts()).isEqualTo(1);
        assertThat(event.nextAttemptAt()).isAfter(NOW);
    }

    @Test
    void exhaustedAttemptsAreCountedExactlyAndFailWithRetryExhaustedCategory() {
        AccountAuditOutbox event = auditEvent();
        when(accountAudits.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));
        org.mockito.Mockito.doThrow(new AuditStoreException("still unavailable"))
            .when(auditDelivery).deliver(any(), any());

        dispatcher(1).dispatchPending();

        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.FAILED);
        assertThat(event.lastErrorCategory()).isEqualTo("RETRY_EXHAUSTED");
        // The single permitted attempt is counted; the previous undercount bug recorded zero here.
        assertThat(event.attempts()).isEqualTo(1);
    }

    @Test
    void permanentRejectionFailsImmediatelyAndCountsTheAttempt() {
        AccountAuditOutbox event = auditEvent();
        when(accountAudits.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));
        org.mockito.Mockito.doThrow(new PermanentAuditDeliveryException("INTEGRITY_CONFLICT", "conflict"))
            .when(auditDelivery).deliver(any(), any());

        dispatcher(5).dispatchPending();

        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.FAILED);
        assertThat(event.lastErrorCategory()).isEqualTo("INTEGRITY_CONFLICT");
        assertThat(event.attempts()).isEqualTo(1);
    }

    @Test
    void operatorRedriveReopensAFailedAccountAuditEventAndResetsAttempts() {
        AccountAuditOutbox event = auditEvent();
        event.attempted();
        event.failed(NOW, "RETRY_EXHAUSTED");
        when(accountAudits.findById(event.eventId())).thenReturn(Optional.of(event));

        boolean redriven = dispatcher(2).redrive(event.eventId());

        assertThat(redriven).isTrue();
        assertThat(event.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.PENDING);
        assertThat(event.redriveCount()).isEqualTo(1);
        assertThat(event.attempts()).isZero();
    }

    @Test
    void operatorRedriveIgnoresNonFailedAccountAuditEvents() {
        AccountAuditOutbox event = auditEvent();
        when(accountAudits.findById(event.eventId())).thenReturn(Optional.of(event));

        assertThat(dispatcher(2).redrive(event.eventId())).isFalse();
        verify(accountAudits, never()).save(any());
    }

    private static AccountAuditOutbox auditEvent() {
        return new AccountAuditOutbox(UUID.randomUUID(), "op-1", "corr-1", "actor-1", CLIENT_ID, ACCOUNT_ID,
            "ACCOUNT_CREATED", "SUCCEEDED", NOW);
    }
}

package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * The dispatcher's orchestration: which outcome reaches which settlement, under which claim.
 *
 * <p><b>The claim service is a Mockito mock and the store is {@link InMemoryAuditPort}.</b>
 * Nothing here is evidence of locking, claim expiry or transaction boundaries - those are
 * proven against PostgreSQL in {@code AuditDispatchIT} and {@code AuditDispatchConcurrencyIT}.
 */
class AuditDispatchServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-13T02:00:00Z");

    private final AuditOutboxClaimService claims = mock(AuditOutboxClaimService.class);
    private final InMemoryAuditPort store = new InMemoryAuditPort();
    private final AuditDispatchService dispatch = new AuditDispatchService(claims, store);

    @BeforeEach
    void nothingIsStale() {
        when(claims.recoverStaleClaims()).thenReturn(Map.of());
    }

    private static AuditOutbox pendingRecord() {
        AuditEvent event = AuditEvent.of(UUID.randomUUID(), AuditAction.USER_PROFILE_UPDATED,
                AuditOutcome.SUCCEEDED, null, null, NOW, CorrelationId.fresh(), AuditPayload.empty());
        return AuditOutbox.pending(event,
                AuditIdempotencyKey.forRequest(AuditAction.USER_PROFILE_UPDATED, "req-" + UUID.randomUUID()), NOW);
    }

    private void claimed(AuditOutbox... records) {
        when(claims.claimBatch(anyString())).thenReturn(List.of(records));
    }

    @Test
    void anEventTheStoreAcceptsIsSettledAsDeliveredUnderTheTokenItWasClaimedWith() {
        AuditOutbox record = pendingRecord();
        claimed(record);
        when(claims.settle(eq(record.eventId()), anyString(), eq(AuditDeliveryOutcome.ACCEPTED)))
                .thenReturn(AuditSettlement.DELIVERED);

        AuditDispatchResult result = dispatch.dispatchBatch();

        ArgumentCaptor<String> claimToken = ArgumentCaptor.forClass(String.class);
        verify(claims).claimBatch(claimToken.capture());
        verify(claims).settle(record.eventId(), claimToken.getValue(), AuditDeliveryOutcome.ACCEPTED);
        assertThat(result.claimed()).isEqualTo(1);
        assertThat(result.settled(AuditSettlement.DELIVERED)).isEqualTo(1);
        assertThat(result.failedEventIds()).isEmpty();
        assertThat(store.storedEvent(record.eventId())).isPresent();
    }

    @Test
    void anIdenticalEventAlreadyStoredIsSettledAsAlreadyPresent() {
        AuditOutbox record = pendingRecord();
        store.deliver(record.asEvent());
        claimed(record);
        when(claims.settle(any(), anyString(), any())).thenReturn(AuditSettlement.DELIVERED);

        dispatch.dispatchBatch();

        verify(claims).settle(eq(record.eventId()), anyString(), eq(AuditDeliveryOutcome.ALREADY_PRESENT));
    }

    @Test
    void aConflictingFinalRecordIsSettledAsConflictedAndReportedForTheAlert() {
        AuditOutbox record = pendingRecord();
        store.deliver(AuditEvent.of(record.eventId(), AuditAction.USER_PROFILE_UPDATED, AuditOutcome.DENIED,
                null, null, NOW, CorrelationId.fresh(), AuditPayload.empty()));
        claimed(record);
        when(claims.settle(any(), anyString(), eq(AuditDeliveryOutcome.CONFLICTED)))
                .thenReturn(AuditSettlement.CONFLICTED);

        AuditDispatchResult result = dispatch.dispatchBatch();

        assertThat(result.settled(AuditSettlement.CONFLICTED)).isEqualTo(1);
        assertThat(result.failedEventIds()).containsExactly(record.eventId());
    }

    @Test
    void anUnavailableStoreIsSettledAsAFailedAttempt() {
        AuditOutbox record = pendingRecord();
        store.makeUnavailable();
        claimed(record);
        when(claims.settle(any(), anyString(), eq(AuditDeliveryOutcome.UNAVAILABLE)))
                .thenReturn(AuditSettlement.RETRY_SCHEDULED);

        AuditDispatchResult result = dispatch.dispatchBatch();

        assertThat(result.settled(AuditSettlement.RETRY_SCHEDULED)).isEqualTo(1);
        assertThat(result.failedEventIds()).isEmpty();
    }

    @Test
    void anExhaustedBudgetIsReportedForTheAlert() {
        AuditOutbox record = pendingRecord();
        store.makeUnavailable();
        claimed(record);
        when(claims.settle(any(), anyString(), eq(AuditDeliveryOutcome.UNAVAILABLE)))
                .thenReturn(AuditSettlement.FAILED);

        assertThat(dispatch.dispatchBatch().failedEventIds()).containsExactly(record.eventId());
    }

    @Test
    void aPortThatThrowsIsSettledAsAnErrorRatherThanLeftClaimed() {
        AuditPort throwing = event -> {
            throw new IllegalStateException("adapter defect");
        };
        AuditDispatchService withThrowingPort = new AuditDispatchService(claims, throwing);
        AuditOutbox record = pendingRecord();
        claimed(record);
        when(claims.settleAfterError(eq(record.eventId()), anyString())).thenReturn(AuditSettlement.RETRY_SCHEDULED);

        withThrowingPort.dispatchBatch();

        verify(claims).settleAfterError(eq(record.eventId()), anyString());
        verify(claims, never()).settle(any(), anyString(), any());
    }

    @Test
    void aStaleClaimRecoveredIntoFailedIsReportedForTheAlert() {
        UUID staleEventId = UUID.randomUUID();
        when(claims.recoverStaleClaims()).thenReturn(Map.of(staleEventId, AuditSettlement.FAILED));
        claimed();

        AuditDispatchResult result = dispatch.dispatchBatch();

        assertThat(result.recoveredClaims()).isEqualTo(1);
        assertThat(result.claimed()).isZero();
        assertThat(result.failedEventIds()).containsExactly(staleEventId);
    }

    @Test
    void nothingDispatchableMeansNoDelivery() {
        claimed();

        AuditDispatchResult result = dispatch.dispatchBatch();

        assertThat(result.claimed()).isZero();
        assertThat(store.deliveryAttempts()).isZero();
    }

    @Test
    void eachBatchClaimsWithAFreshToken() {
        claimed();

        dispatch.dispatchBatch();
        dispatch.dispatchBatch();

        ArgumentCaptor<String> tokens = ArgumentCaptor.forClass(String.class);
        verify(claims, org.mockito.Mockito.times(2)).claimBatch(tokens.capture());
        assertThat(tokens.getAllValues()).doesNotHaveDuplicates();
    }
}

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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Redrive decisions that need no database.
 *
 * <p><b>The repository and append service are Mockito mocks.</b> The row lock that makes
 * concurrent redrives safe, and the single transaction binding the reopened record to its audit
 * event, are proven in {@code AuditDispatchIT}.
 */
class AuditRedriveServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-13T02:00:00Z");
    private static final UUID ACTOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final CorrelationId CORRELATION = new CorrelationId("req-redrive");

    private final AuditOutboxRepository outbox = mock(AuditOutboxRepository.class);
    private final AuditAppendService auditAppend = mock(AuditAppendService.class);
    private final AuditRedriveService redrive =
            new AuditRedriveService(outbox, auditAppend, Clock.fixed(NOW, ZoneOffset.UTC));

    private static AuditOutbox pendingRecord() {
        AuditEvent event = AuditEvent.of(UUID.randomUUID(), AuditAction.USER_DISABLED, AuditOutcome.SUCCEEDED,
                null, null, NOW, CorrelationId.fresh(), AuditPayload.empty());
        return AuditOutbox.pending(event,
                AuditIdempotencyKey.forRequest(AuditAction.USER_DISABLED, "req-" + UUID.randomUUID()), NOW);
    }

    private static AuditOutbox exhaustedRecord() {
        AuditOutbox record = pendingRecord();
        AuditDispatchPolicy policy = AuditDispatchPolicy.defaults();
        for (int attempt = 0; attempt < AuditDispatchPolicy.CONFIRMED_MAX_ATTEMPTS; attempt++) {
            record.claim("dispatcher", NOW);
            record.afterFailedAttempt(policy, "FINAL_STORE_UNAVAILABLE", NOW);
        }
        return record;
    }

    @Test
    void aFailedEventIsReopenedAndOneRedriveEventNamingItIsAppended() {
        AuditOutbox failed = exhaustedRecord();
        when(outbox.findByEventIdForUpdate(failed.eventId())).thenReturn(Optional.of(failed));

        assertThat(redrive.redrive(failed.eventId(), ACTOR_ID, "redrive-1", CORRELATION)).isTrue();

        assertThat(failed.status()).isEqualTo(AuditOutboxStatus.PENDING);
        assertThat(failed.attemptCount()).isZero();
        verify(auditAppend).append(
                eq(AuditIdempotencyKey.forRequest(AuditAction.AUDIT_EVENT_REDRIVEN, "redrive-1")),
                eq(AuditAction.AUDIT_EVENT_REDRIVEN),
                eq(AuditOutcome.SUCCEEDED),
                eq(ACTOR_ID),
                isNull(),
                eq(CORRELATION),
                eq(AuditPayload.of(AuditChangeSet.of(
                        AuditChange.set(AuditField.REDRIVEN_EVENT_ID, failed.eventId().toString()),
                        AuditChange.set(AuditField.EXHAUSTED_ATTEMPT_COUNT, "3")))));
    }

    @Test
    void anEventThatIsNotFailedIsANoOpAndEmitsNoAuditEvent() {
        AuditOutbox pending = pendingRecord();
        when(outbox.findByEventIdForUpdate(pending.eventId())).thenReturn(Optional.of(pending));

        assertThat(redrive.redrive(pending.eventId(), ACTOR_ID, "redrive-1", CORRELATION)).isFalse();

        assertThat(pending.redriveCount()).isZero();
        verifyNoInteractions(auditAppend);
    }

    @Test
    void anUnknownEventIsNotFound() {
        UUID unknown = UUID.randomUUID();
        when(outbox.findByEventIdForUpdate(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> redrive.redrive(unknown, ACTOR_ID, "redrive-1", CORRELATION))
                .isInstanceOf(AuditEventNotFoundException.class);
        verifyNoInteractions(auditAppend);
    }
}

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

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Releases a FAILED audit event for redelivery, and audits that it was done.
 *
 * <p><b>Internal capability only; no caller exists yet.</b> This service trusts its caller to
 * have authenticated and authorised {@code actorUserId}. Who may redrive, through which
 * authenticated operational interface, and which audit events record the redrive request and
 * its result is an open decision recorded against UM-TR-24, deferred until principals (UM-009)
 * and permissions (UM-011) exist. Do not expose this through an HTTP route, OpenAPI operation or
 * maintenance command before that decision is made.
 *
 * <p>A redrive redelivers the <em>same</em> event: {@link AuditOutbox#reopenForRedrive} keeps
 * the event ID, so redelivery converges on one final record rather than appending a second.
 */
@Service
public class AuditRedriveService {

    private final AuditOutboxRepository outbox;
    private final AuditAppendService auditAppend;
    private final Clock clock;

    public AuditRedriveService(AuditOutboxRepository outbox, AuditAppendService auditAppend, Clock clock) {
        this.outbox = outbox;
        this.auditAppend = auditAppend;
        this.clock = clock;
    }

    /**
     * Reopens a FAILED event for dispatch and appends an {@link AuditAction#AUDIT_EVENT_REDRIVEN}
     * record naming it, in one transaction.
     *
     * <p>The row lock makes concurrent redrives safe: the second waits, then finds the record
     * PENDING and does nothing, so one failure cannot be redriven - or audited - twice.
     *
     * <p>The appended event records the <em>request</em> only: who asked, which event, and how
     * many attempts it had spent. The redelivery's result is visible on the redriven event's own
     * outbox record. That split is provisional under the open decision above.
     *
     * @param requestKey the natural key of the redrive request, so a replayed request converges
     * @return false when the event was not FAILED - a no-op, which emits no audit event
     * @throws AuditEventNotFoundException when no outbox record carries {@code eventId}
     */
    @Transactional
    public boolean redrive(UUID eventId, UUID actorUserId, String requestKey, CorrelationId correlationId) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        // A redrive is an administrative act, so unlike a system event it always has an actor.
        Objects.requireNonNull(actorUserId, "actorUserId must not be null");
        Objects.requireNonNull(correlationId, "correlationId must not be null");

        AuditOutbox record = outbox.findByEventIdForUpdate(eventId)
                .orElseThrow(() -> new AuditEventNotFoundException(eventId));

        int exhaustedAttempts = record.attemptCount();
        if (!record.reopenForRedrive(clock.instant().truncatedTo(ChronoUnit.MICROS))) {
            return false;
        }

        auditAppend.append(
                AuditIdempotencyKey.forRequest(AuditAction.AUDIT_EVENT_REDRIVEN, requestKey),
                AuditAction.AUDIT_EVENT_REDRIVEN,
                AuditOutcome.SUCCEEDED,
                actorUserId,
                // A redrive concerns an audit event, not a user.
                null,
                correlationId,
                AuditPayload.of(AuditChangeSet.of(
                        AuditChange.set(AuditField.REDRIVEN_EVENT_ID, eventId.toString()),
                        AuditChange.set(AuditField.EXHAUSTED_ATTEMPT_COUNT, Integer.toString(exhaustedAttempts)))));
        return true;
    }
}

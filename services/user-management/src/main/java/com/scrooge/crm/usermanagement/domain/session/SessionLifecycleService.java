package com.scrooge.crm.usermanagement.domain.session;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;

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

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendConflictException;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditDenialReason;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchResult;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditEventNotFoundException;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxClaimService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadService;
import com.scrooge.crm.usermanagement.domain.audit.AuditRedriveService;
import com.scrooge.crm.usermanagement.domain.audit.AuditSettlement;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opens and ends CRM sessions.
 *
 * <p>Termination here is the authoritative act. Calling Cognito's revoke or
 * global sign-out alongside it is defence in depth and must never be treated as
 * the enforcement mechanism: AWS states plainly that other requests may remain
 * valid until the token expires, so only the row this service writes reliably
 * stops the next protected request.
 */
@Service
public class SessionLifecycleService {

    private final CrmSessionRepository sessions;
    private final AuditAppendService auditAppend;
    private final Clock clock;

    public SessionLifecycleService(CrmSessionRepository sessions, AuditAppendService auditAppend, Clock clock) {
        this.sessions = sessions;
        this.auditAppend = auditAppend;
        this.clock = clock;
    }

    /**
     * Establishes the authoritative CRM session for one Cognito refresh-token family, and
     * records that the user has logged into the CRM.
     *
     * <p>Created lazily by the first protected request rather than by a Cognito trigger, which
     * keeps the trigger free of database access. Under the confirmed audit definition that is
     * also the moment a CRM login happens: a user who obtains Cognito tokens but never
     * establishes a session has authenticated with the identity provider, not logged into the
     * CRM.
     *
     * <p>The session and its {@link AuditAction#LOGIN_SUCCEEDED} event are written in the
     * caller's transaction, so neither can commit without the other. The session is anchored at
     * the token's original {@code auth_time}, and the login event is dated at it too, so a
     * lazily created row can extend neither the absolute deadline nor the recorded login time.
     *
     * <p>{@link Propagation#MANDATORY}: the caller must already hold the user row lock that
     * serialises concurrent first requests and has decided the user may hold a session. The
     * checks below are a backstop against a caller that did not, not the policy.
     *
     * @throws IllegalStateException if the user may not hold protected access or the token
     *         subject is not bound to this user
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public CrmSession establish(CrmUser user, SessionIdentity identity, CorrelationId correlationId) {
        Objects.requireNonNull(user, "user must not be null");
        Objects.requireNonNull(identity, "identity must not be null");
        Objects.requireNonNull(correlationId, "correlationId must not be null");
        if (!user.permitsProtectedAccess()) {
            throw new IllegalStateException("a session can only be established for a user with protected access: " + user.id());
        }
        if (!identity.subject().equals(user.cognitoSub())) {
            throw new IllegalStateException("the token subject is not bound to user " + user.id());
        }

        // Flushed so a duplicate origin_jti surfaces here, against uq_crm_session_origin_jti,
        // rather than at a later commit.
        CrmSession session = sessions.saveAndFlush(CrmSession.open(
                UUID.randomUUID(), user.id(), identity, clock.instant().truncatedTo(ChronoUnit.MICROS)));

        auditAppend.appendOccurredAt(
                AuditIdempotencyKey.forSession(AuditAction.LOGIN_SUCCEEDED, identity),
                AuditAction.LOGIN_SUCCEEDED,
                AuditOutcome.SUCCEEDED,
                user.id(),
                user.id(),
                identity.authenticatedAt(),
                correlationId,
                AuditPayload.empty());
        return session;
    }

    /**
     * Ends one session, leaving the user's other sessions untouched.
     *
     * <p>This is ordinary logout: signing out on a laptop must not sign out a
     * separate desktop session. Idempotent, so a repeated logout is not an error.
     */
    @Transactional
    public void terminate(UUID sessionId, SessionTerminationReason reason) {
        if (reason.isAccountWide()) {
            throw new IllegalArgumentException(
                    "account-wide reason used for a single-session termination: " + reason);
        }
        sessions.findById(sessionId).ifPresent(session -> session.terminate(reason, clock.instant()));
    }

    /**
     * Ends every session the user holds, on every device, including the one that
     * initiated the change. Advances the authentication cutoff in the same
     * transaction, so an issued token with no session row cannot sign in later.
     *
     * <p>Required after a password change, an accepted administrator reset, a completed reset, an activated email
     * change, disabling, deletion and MFA recovery. The rows are locked for
     * update; a sign-in racing this call is ordered against it by the user row lock
     * that session establishment takes.
     *
     * @return how many sessions were ended, for the audit record
     */
    @Transactional
    public int terminateAllForUser(CrmUser user, SessionTerminationReason reason) {
        if (!reason.isAccountWide()) {
            throw new IllegalArgumentException(
                    "single-session reason used for an account-wide termination: " + reason);
        }
        Instant now = clock.instant();
        Objects.requireNonNull(user, "user must not be null").revokeAuthenticationAt(now);
        List<CrmSession> active = sessions.findActiveByUserIdForUpdate(user.id());
        active.forEach(session -> session.terminate(reason, now));
        return active.size();
    }
}

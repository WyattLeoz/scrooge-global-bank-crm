package com.scrooge.crm.usermanagement.domain.emailchange;

import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.notification.*;

import com.scrooge.crm.usermanagement.domain.authorization.*;

import com.scrooge.crm.usermanagement.domain.session.*;

import com.scrooge.crm.usermanagement.domain.identity.*;

import com.scrooge.crm.usermanagement.domain.audit.*;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Redeems a verified-address code and atomically starts the provider email-change command. */
@Service
public class EmailChangeVerificationService {

    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final long ROOT_FRESHNESS_SECONDS = 5 * 60;

    private final CrmUserRepository users;
    private final CrmSessionRepository sessions;
    private final EmailChangeRequestRepository requests;
    private final CrmEmailReservationRepository reservations;
    private final EmailChangeCodes codes;
    private final SessionPolicy sessionPolicy;
    private final SessionLifecycleService sessionLifecycle;
    private final IdentityCommandService identityCommands;
    private final AuditAppendService audit;
    private final Clock clock;

    public EmailChangeVerificationService(CrmUserRepository users, CrmSessionRepository sessions,
            EmailChangeRequestRepository requests, CrmEmailReservationRepository reservations, EmailChangeCodes codes,
            SessionPolicy sessionPolicy, SessionLifecycleService sessionLifecycle, IdentityCommandService identityCommands,
            AuditAppendService audit, Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.requests = requests;
        this.reservations = reservations;
        this.codes = codes;
        this.sessionPolicy = sessionPolicy;
        this.sessionLifecycle = sessionLifecycle;
        this.identityCommands = identityCommands;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(noRollbackFor = EmailChangeVerificationException.class)
    public EmailChangeRequest verify(SessionIdentity identity, UUID userId, UUID requestId, String code) {
        Objects.requireNonNull(identity, "identity");
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        CrmUser user = users.findAllByIdForUpdate(List.of(userId)).stream().findFirst()
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN));
        CrmSession session = sessions.findByOriginJtiForUpdate(identity.originJti())
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.SESSION_UNKNOWN));
        if (!session.userId().equals(userId) || !session.cognitoSub().equals(identity.subject())
                || !session.authenticatedAt().equals(identity.authenticatedAt().truncatedTo(ChronoUnit.MICROS))) {
            throw new ActorAuthorizationException(DenialReason.SESSION_IDENTITY_MISMATCH);
        }
        EmailChangeRequest request = requests.findByIdForUpdate(requestId)
                .filter(found -> found.userId().equals(userId))
                .orElseThrow(() -> new UserNotFoundException(userId));
        boolean codeMatches = codes.matches(requestId, code, request.verificationCodeHash());
        if (isReplay(request, session, codeMatches)) {
            return request;
        }
        requireLiveSession(session, user, now);
        if (user.role() == Role.ROOT_ADMIN && !identity.authenticatedAt().plusSeconds(ROOT_FRESHNESS_SECONDS).isAfter(now)) {
            throw new ReauthenticationRequiredException();
        }
        if (request.status() != EmailChangeStatus.PENDING) {
            throw new IllegalStateException("email change is not pending");
        }
        if (!request.expiresAt().isAfter(now)) {
            request.expire(now);
            releasePendingReservation(requestId);
            throw new EmailChangeVerificationException("VERIFICATION_EXPIRED");
        }
        if (!codeMatches) {
            if (request.recordFailedAttempt(now) >= MAX_FAILED_ATTEMPTS) {
                request.fail(now);
                releasePendingReservation(requestId);
                audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_EMAIL_CHANGE_ACTIVATED, requestId.toString()),
                        AuditAction.USER_EMAIL_CHANGE_ACTIVATED, AuditOutcome.FAILED, request.initiatedByUserId(), userId,
                        CorrelationId.fresh(), AuditPayload.empty());
            }
            throw new EmailChangeVerificationException(request.status() == EmailChangeStatus.FAILED
                    ? "VERIFICATION_ATTEMPTS_EXHAUSTED" : "VERIFICATION_CODE_INVALID");
        }
        request.beginApplying(now);
        user.beginCredentialTransition(requestId, CredentialTransitionType.EMAIL_CHANGE, now);
        sessionLifecycle.terminateAllForUser(userId, SessionTerminationReason.EMAIL_CHANGE_ACTIVATED);
        identityCommands.enqueue(userId, IdentityCommandType.ACTIVATE_EMAIL,
                IdentityCommandKey.forRequest(IdentityCommandType.ACTIVATE_EMAIL, userId, requestId.toString()));
        return request;
    }

    private static boolean isReplay(EmailChangeRequest request, CrmSession session, boolean codeMatches) {
        return codeMatches && (request.status() == EmailChangeStatus.APPLYING || request.status() == EmailChangeStatus.COMPLETED
                || request.status() == EmailChangeStatus.FAILED) && session.status() == SessionStatus.TERMINATED
                && session.terminationReason() == SessionTerminationReason.EMAIL_CHANGE_ACTIVATED;
    }

    private void requireLiveSession(CrmSession session, CrmUser user, Instant now) {
        if (sessionPolicy.evaluate(session.status(), session.authenticatedAt(), session.lastActivityAt(), now).permitsAccess()
                && user.status() == AccountStatus.ACTIVE && user.credentialTransitionId() == null) {
            return;
        }
        throw new ActorAuthorizationException(DenialReason.SESSION_TERMINATED);
    }

    private void releasePendingReservation(UUID requestId) {
        reservations.findByPendingRequestIdForUpdate(requestId).ifPresent(reservation -> {
            if (reservation.retainedBeforePending()) {
                reservation.releasePending(requestId);
            } else {
                reservations.delete(reservation);
            }
        });
    }
}

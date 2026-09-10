package com.scrooge.crm.usermanagement.domain;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Answers "may this session act right now?" for every consuming CRM service.
 *
 * <p>This is the hot path of the whole system: under the freshness policy every
 * protected request in every service runs one of these checks, so User Management
 * carries the highest request rate in the CRM despite owning its smallest domain.
 *
 * <p>The check must observe committed state. It is deliberately not served from a
 * lagging read replica, even though the architecture routes read-heavy queries
 * there, because a just-committed demotion or disable has to be visible to the
 * very next check.
 */
@Service
public class AuthorizationCheckService {

    private final CrmSessionRepository sessions;
    private final SessionPolicy policy;
    private final Clock clock;

    public AuthorizationCheckService(CrmSessionRepository sessions, SessionPolicy policy, Clock clock) {
        this.sessions = sessions;
        this.policy = policy;
        this.clock = clock;
    }

    /**
     * Evaluates a session against current committed state.
     *
     * <p>Order matters. Session validity is decided first so that an expired or
     * terminated session is reported as such rather than being masked by the
     * account state, which keeps the denial reasons meaningful in the audit trail.
     *
     * @param activityEligibleEndpoint whether the endpoint being called is
     *                                 classified server-side as able to count as
     *                                 user activity
     * @param userInitiated            whether the caller asserted the request was
     *                                 user-initiated; a signal that is validated,
     *                                 never trusted on its own
     */
    @Transactional
    public AuthorizationDecision check(UUID sessionId, boolean activityEligibleEndpoint, boolean userInitiated) {
        Instant now = clock.instant();

        Optional<AuthorizationSnapshot> found = sessions.findAuthorizationSnapshot(sessionId);
        if (found.isEmpty()) {
            return AuthorizationDecision.denied(AuthorizationDecision.DenialReason.SESSION_UNKNOWN);
        }
        AuthorizationSnapshot snapshot = found.get();

        SessionValidity validity = policy.evaluate(
                snapshot.sessionStatus(), snapshot.authenticatedAt(), snapshot.lastActivityAt(), now);
        if (!validity.permitsAccess()) {
            return AuthorizationDecision.deniedBySession(validity);
        }

        if (!snapshot.accountStatus().permitsProtectedAccess()) {
            return AuthorizationDecision.denied(AuthorizationDecision.DenialReason.ACCOUNT_NOT_ACTIVE);
        }

        // Only now, on an otherwise successful check, may the inactivity deadline
        // move. Advancing it before the verdict would let a denied request keep a
        // dead session breathing.
        if (policy.qualifiesAsActivity(activityEligibleEndpoint, userInitiated)) {
            sessions.findById(sessionId).ifPresent(session -> session.recordActivity(now));
        }

        return AuthorizationDecision.granted(snapshot.userId(), snapshot.role(), snapshot.accountStatus());
    }
}

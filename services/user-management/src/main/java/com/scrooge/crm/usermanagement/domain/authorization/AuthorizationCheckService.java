package com.scrooge.crm.usermanagement.domain.authorization;

import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Answers "may this session act right now?" for every consuming CRM service, establishing the
 * session first if this is its first protected request.
 *
 * <p>This is the hot path of the whole system: under the freshness policy every
 * protected request in every service runs one of these checks, so User Management
 * carries the highest request rate in the CRM despite owning its smallest domain.
 * An ordinary check is one indexed read; a qualifying one adds one conditional update.
 * Only a first request for a refresh-token family takes a lock.
 *
 * <p>The check must observe committed state. It is deliberately not served from a
 * lagging read replica, even though the architecture routes read-heavy queries
 * there, because a just-committed demotion or disable has to be visible to the
 * very next check.
 */
@Service
public class AuthorizationCheckService {

    private final CrmSessionRepository sessions;
    private final CrmUserRepository users;
    private final SessionLifecycleService sessionLifecycle;
    private final SessionPolicy policy;
    private final Clock clock;

    public AuthorizationCheckService(
            CrmSessionRepository sessions,
            CrmUserRepository users,
            SessionLifecycleService sessionLifecycle,
            SessionPolicy policy,
            Clock clock) {
        this.sessions = sessions;
        this.users = users;
        this.sessionLifecycle = sessionLifecycle;
        this.policy = policy;
        this.clock = clock;
    }

    /**
     * Verifies or establishes the session a token belongs to, then evaluates it against current
     * committed state, in one transaction.
     *
     * @param token token-derived session identity, validated by the consuming service
     * @param activity server classification and user-initiated activity signal
     * @param correlationId the initiating protected request, recorded on a login this check
     *        establishes
     */
    @Transactional
    public AuthorizationDecision check(SessionIdentity token, SessionActivity activity, CorrelationId correlationId) {
        return check(token, activity, correlationId, new AuthorizationCheckTrace());
    }

    /**
     * {@link #check(SessionIdentity, SessionActivity, CorrelationId)}, also recording into
     * {@code trace} where the check spent its time.
     */
    @Transactional
    public AuthorizationDecision check(
            SessionIdentity token, SessionActivity activity, CorrelationId correlationId, AuthorizationCheckTrace trace) {
        Objects.requireNonNull(token, "token must not be null");
        Objects.requireNonNull(activity, "activity must not be null");
        Objects.requireNonNull(correlationId, "correlationId must not be null");
        Objects.requireNonNull(trace, "trace must not be null");

        long started = System.nanoTime();
        try {
            // Microseconds, as TIMESTAMPTZ stores them, so a stored auth_time compares equal to the
            // token's and a database cutoff agrees with the in-memory verdict.
            SessionIdentity identity = new SessionIdentity(
                    token.subject(), token.originJti(), token.authenticatedAt().truncatedTo(ChronoUnit.MICROS));
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

            Optional<AuthorizationSnapshot> snapshot = sessions.findAuthorizationSnapshot(identity.originJti());
            trace.firstRead(System.nanoTime() - started);
            if (snapshot.isEmpty()) {
                Optional<AuthorizationDecision> refusal = establishSession(identity, correlationId, now, trace);
                if (refusal.isPresent()) {
                    trace.path(AuthorizationCheckTrace.Path.REFUSED);
                    return refusal.get();
                }
                snapshot = sessions.findAuthorizationSnapshot(identity.originJti());
            }
            return snapshot
                    .map(found -> evaluate(found, identity, activity, now))
                    .orElseGet(() -> AuthorizationDecision.denied(DenialReason.SESSION_UNKNOWN));
        } finally {
            trace.body(System.nanoTime() - started);
        }
    }

    /**
     * Creates the session for a first protected request, or explains why not.
     *
     * <p>Nothing is written on refusal - no session and no login event - so a denied
     * establishment can never appear in the audit trail as a successful CRM login.
     *
     * @return a refusal, or empty once a session exists, whether this request created it or a
     *         concurrent first request did while this one waited for the user lock
     */
    private Optional<AuthorizationDecision> establishSession(
            SessionIdentity identity, CorrelationId correlationId, Instant now, AuthorizationCheckTrace trace) {

        long locking = System.nanoTime();
        Optional<CrmUser> owner = users.findByCognitoSubForUpdate(identity.subject());
        trace.lockWait(System.nanoTime() - locking);
        if (owner.isEmpty()) {
            return Optional.of(AuthorizationDecision.denied(DenialReason.ACCOUNT_UNKNOWN));
        }
        // Re-read under the lock: a concurrent first request may have committed this family's
        // session while this one waited. Creating another would hit the unique index instead.
        if (sessions.existsByOriginJti(identity.originJti())) {
            trace.path(AuthorizationCheckTrace.Path.JOINED);
            return Optional.empty();
        }

        CrmUser user = owner.get();
        if (!user.status().permitsProtectedAccess()) {
            return Optional.of(AuthorizationDecision.denied(DenialReason.ACCOUNT_NOT_ACTIVE));
        }
        if (user.rejectsAuthentication(identity.authenticatedAt())) {
            return Optional.of(AuthorizationDecision.denied(DenialReason.SESSION_TERMINATED));
        }
        if (user.credentialTransitionId() != null) {
            // A pending credential transition prevents new sessions without ending old ones.
            return Optional.of(AuthorizationDecision.denied(DenialReason.CREDENTIAL_TRANSITION_ACTIVE));
        }

        // A new session's last activity is its authentication, so both deadlines run from
        // auth_time. Establishing an already-expired session would record a login that never
        // granted access.
        SessionValidity validity = policy.evaluate(
                SessionStatus.ACTIVE, identity.authenticatedAt(), identity.authenticatedAt(), now);
        if (!validity.permitsAccess()) {
            return Optional.of(AuthorizationDecision.deniedBySession(validity));
        }

        long establishing = System.nanoTime();
        sessionLifecycle.establish(user, identity, correlationId);
        trace.establish(System.nanoTime() - establishing);
        trace.path(AuthorizationCheckTrace.Path.ESTABLISHED);
        return Optional.empty();
    }

    /**
     * Order matters. The session's identity is checked first, so a family is never used by a
     * token it was not established for. Session validity is next, so an expired or terminated
     * session is reported as such rather than masked by the account state, which keeps the
     * denial reasons meaningful in the audit trail.
     */
    private AuthorizationDecision evaluate(
            AuthorizationSnapshot snapshot, SessionIdentity identity, SessionActivity activity, Instant now) {

        if (!snapshot.belongsTo(identity)) {
            return AuthorizationDecision.denied(DenialReason.SESSION_IDENTITY_MISMATCH);
        }

        SessionValidity validity = policy.evaluate(
                snapshot.sessionStatus(), snapshot.authenticatedAt(), snapshot.lastActivityAt(), now);
        if (!validity.permitsAccess()) {
            return AuthorizationDecision.deniedBySession(validity);
        }

        // Any request on a live session, activity or not, proves its page did not go away: a
        // reload's first request cancels the mark its pagehide left. Only when there is a mark, so
        // the ordinary check stays one read. An expired session keeps its mark for the recorder.
        if (snapshot.pageHiddenAt() != null) {
            sessions.clearPageHidden(snapshot.sessionId());
        }

        if (!snapshot.accountStatus().permitsProtectedAccess()) {
            return AuthorizationDecision.denied(DenialReason.ACCOUNT_NOT_ACTIVE);
        }

        if (snapshot.credentialTransitionId() != null) {
            return AuthorizationDecision.denied(DenialReason.CREDENTIAL_TRANSITION_ACTIVE);
        }

        // Only now, on an otherwise successful check, may the inactivity deadline move.
        // Advancing it before the verdict would let a denied request keep a dead session
        // breathing.
        if (policy.qualifiesAsActivity(activity)) {
            int advanced = sessions.recordQualifyingActivity(
                    snapshot.sessionId(), now, policy.inactivityCutoff(now), policy.absoluteCutoff(now));
            if (advanced == 0) {
                // Between the read and the update, either a concurrent request advanced the
                // session to now or later, or it stopped being valid. Decide again from committed
                // state, without counting this request's activity a second time.
                return sessions.findAuthorizationSnapshot(identity.originJti())
                        .map(current -> evaluate(current, identity, SessionActivity.none(), now))
                        .orElseGet(() -> AuthorizationDecision.denied(DenialReason.SESSION_UNKNOWN));
            }
        }

        return AuthorizationDecision.granted(snapshot.userId(), snapshot.role(), snapshot.accountStatus());
    }
}

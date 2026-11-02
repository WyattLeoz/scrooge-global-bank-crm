package com.scrooge.crm.usermanagement.domain.authorization;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.Role;

import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The authoritative state one authorisation check needs, read in a single query.
 *
 * <p>A snapshot of committed state at read time — not a decision, and not
 * cacheable. Callers must re-read on every protected request; reusing a previous
 * positive result across requests is exactly what the freshness policy forbids.
 *
 * @param sessionSubject the Cognito subject the session was established for
 * @param authenticatedAt the original {@code auth_time} the session was established with
 * @param pageHiddenAt when the page said it was going away, if no request has come since; read
 *        here so the ordinary check only writes when there is a mark to clear
 */
public record AuthorizationSnapshot(
        UUID sessionId,
        String sessionSubject,
        Instant authenticatedAt,
        Instant lastActivityAt,
        SessionStatus sessionStatus,
        UUID userId,
        Role role,
        AccountStatus accountStatus,
        UUID credentialTransitionId,
        Instant pageHiddenAt) {

    /** A snapshot of a session with no page-hidden mark. */
    public AuthorizationSnapshot(
            UUID sessionId,
            String sessionSubject,
            Instant authenticatedAt,
            Instant lastActivityAt,
            SessionStatus sessionStatus,
            UUID userId,
            Role role,
            AccountStatus accountStatus,
            UUID credentialTransitionId) {
        this(sessionId, sessionSubject, authenticatedAt, lastActivityAt, sessionStatus, userId, role,
                accountStatus, credentialTransitionId, null);
    }

    /**
     * Whether this session was established for the token presenting it. Both the subject and
     * the original authentication time must match; the {@code origin_jti} already did, or this
     * snapshot would not have been found.
     */
    public boolean belongsTo(SessionIdentity identity) {
        return Objects.equals(sessionSubject, identity.subject())
                && Objects.equals(authenticatedAt, identity.authenticatedAt());
    }
}

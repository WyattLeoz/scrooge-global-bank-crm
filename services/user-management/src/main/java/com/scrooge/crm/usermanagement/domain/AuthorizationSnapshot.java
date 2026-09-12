package com.scrooge.crm.usermanagement.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * The authoritative state one authorisation check needs, read in a single query.
 *
 * <p>A snapshot of committed state at read time — not a decision, and not
 * cacheable. Callers must re-read on every protected request; reusing a previous
 * positive result across requests is exactly what the freshness policy forbids.
 */
public record AuthorizationSnapshot(
        UUID sessionId,
        UUID userId,
        Role role,
        AccountStatus accountStatus,
        UUID credentialTransitionId,
        SessionStatus sessionStatus,
        Instant authenticatedAt,
        Instant lastActivityAt) {
}

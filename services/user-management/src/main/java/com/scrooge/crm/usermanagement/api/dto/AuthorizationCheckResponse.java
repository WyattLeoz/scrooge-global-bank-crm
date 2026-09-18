package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import java.time.Instant;
import java.util.UUID;

/**
 * The authoritative answer for one authorisation check.
 *
 * <p>{@code checkedAt} is the instant the state was read. It exists to make the
 * freshness contract explicit and auditable — it is <em>not</em> a licence to
 * cache. Callers must re-check on every protected request; reusing a positive
 * result across requests is what the freshness policy forbids.
 *
 * <p>On denial, role and status are null. A denied check discloses nothing about
 * the account beyond the reason, so it cannot be used to probe whether a user
 * exists or what role they hold.
 */
public record AuthorizationCheckResponse(
        boolean granted,
        UUID userId,
        String role,
        String accountStatus,
        String denialReason,
        Instant checkedAt) {

    public static AuthorizationCheckResponse from(AuthorizationDecision decision, Instant checkedAt) {
        return new AuthorizationCheckResponse(
                decision.granted(),
                decision.userId(),
                decision.role() == null ? null : decision.role().name(),
                decision.accountStatus() == null ? null : decision.accountStatus().name(),
                decision.denialReason() == null ? null : decision.denialReason().name(),
                checkedAt);
    }
}

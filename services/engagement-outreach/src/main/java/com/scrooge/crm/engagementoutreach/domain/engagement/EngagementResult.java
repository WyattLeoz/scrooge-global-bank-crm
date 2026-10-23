package com.scrooge.crm.engagementoutreach.domain.engagement;

import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import java.time.Instant;

/**
 * The derived engagement of one client: what is cached in {@code engagement_state}, plus the
 * reason to record if the state changed.
 *
 * @param closureReason set only when {@code state} is CLOSED
 * @param failedAttemptsSinceDormant unanswered outbound calls counted toward UNREACHABLE; 0 unless DORMANT or UNREACHABLE
 * @param cooldownUntil end of the NOT_INTERESTED cooldown, or {@code null} if never declined
 */
public record EngagementResult(
        EngagementState state,
        ClosureReason closureReason,
        Instant lastActivityAt,
        Instant lastSuccessfulContactAt,
        Instant lastAttemptAt,
        int failedAttemptsSinceDormant,
        Instant cooldownUntil,
        TransitionReason reasonCode,
        String reasonText) {
}

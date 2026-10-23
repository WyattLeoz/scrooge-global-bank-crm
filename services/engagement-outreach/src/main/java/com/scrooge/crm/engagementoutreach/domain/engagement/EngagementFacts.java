package com.scrooge.crm.engagementoutreach.domain.engagement;

import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Everything the engagement calculation needs about one client, read with bounded aggregate
 * queries (spec §6) so the cost doesn't grow with the client's history.
 *
 * @param relationshipStart when the client joined (SGT date)
 * @param lastReachedAt latest attempt whose outcome reached the client, either direction
 * @param lastInboundAt latest contact the client started
 * @param lastAttemptAt latest attempt of any kind
 * @param failuresSinceDormant unanswered outbound phone calls since {@link EngagementCalculator#dormantSince}
 * @param lastNotInterestedAt latest NOT_INTERESTED, in any campaign
 * @param openClosure the client's open closure, or {@code null}
 */
public record EngagementFacts(
        LocalDate relationshipStart,
        Instant lastReachedAt,
        Instant lastInboundAt,
        Instant lastAttemptAt,
        int failuresSinceDormant,
        Instant lastNotInterestedAt,
        OpenClosure openClosure) {

    public EngagementFacts {
        Objects.requireNonNull(relationshipStart, "relationshipStart");
        if (failuresSinceDormant < 0) {
            throw new IllegalArgumentException("failuresSinceDormant must not be negative");
        }
    }

    public record OpenClosure(ClosureReason reason, Instant closedAt) {
        public OpenClosure {
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(closedAt, "closedAt");
        }
    }
}

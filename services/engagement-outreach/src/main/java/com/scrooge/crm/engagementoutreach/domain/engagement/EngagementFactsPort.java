package com.scrooge.crm.engagementoutreach.domain.engagement;

import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementFacts.OpenClosure;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * Bounded aggregate reads for the engagement calculation (spec §6): a few MAX and COUNT queries
 * on indexed columns, so the cost does not grow with a client's history.
 *
 * <p>{@code asOf} limits every read to what had happened before that instant, to reconstruct a
 * past state (the seed's priority-at-contact replay). {@code null} means everything recorded.
 */
public interface EngagementFactsPort {

    /** Everything except the failure count, which depends on {@code dormantSince}. Empty for an unknown client. */
    Optional<Activity> activity(UUID clientId, Instant asOf);

    /** Unanswered outbound phone calls at or after {@code since} (and before {@code asOf}, if given). */
    int unansweredCallsSince(UUID clientId, Instant since, Instant asOf);

    record Activity(
            LocalDate relationshipStart, Instant lastReachedAt, Instant lastInboundAt, Instant lastAttemptAt,
            Instant lastNotInterestedAt, OpenClosure openClosure) {
    }
}

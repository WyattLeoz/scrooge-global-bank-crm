package com.scrooge.crm.engagementoutreach.domain.history;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import java.time.Instant;
import java.util.UUID;

/**
 * Optional filters for the attempt history; null means "any".
 *
 * @param from inclusive lower bound on {@code occurredAt}
 * @param to exclusive upper bound on {@code occurredAt}
 */
public record AttemptFilter(UUID campaignId, Outcome outcome, Channel channel, Instant from, Instant to) {

    public static AttemptFilter none() {
        return new AttemptFilter(null, null, null, null, null);
    }
}

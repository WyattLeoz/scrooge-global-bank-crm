package com.scrooge.crm.engagementoutreach.domain.rules;

import java.time.Instant;
import java.util.List;

/**
 * What the contact rules need about one client, read from Outreach's own history.
 *
 * @param openClosureAt when the client's open closure took effect; {@code null} if not closed
 * @param openCallbackDueAt due time of the client's OPEN callback; {@code null} if none
 * @param lastNotInterestedAt the latest NOT_INTERESTED attempt; {@code null} if none
 * @param recentOutbound when the OUTBOUND attempts covering at least the rolling window and
 *     today (SGT) happened
 */
public record ContactContext(
        Instant openClosureAt,
        Instant openCallbackDueAt,
        Instant lastNotInterestedAt,
        List<Instant> recentOutbound) {

    public ContactContext {
        recentOutbound = List.copyOf(recentOutbound);
    }
}

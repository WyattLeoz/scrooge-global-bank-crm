package com.scrooge.crm.engagementoutreach.domain.history;

import java.time.Instant;
import java.util.UUID;

/**
 * One line of the merged client timeline.
 *
 * @param at when it happened; for a callback, when it is due
 * @param refId the attempt, transition, callback or closure it comes from
 * @param title short, e.g. "Phone · No answer" or "Dormant → Unreachable"
 * @param detail campaign, reason or status; may be null
 */
public record TimelineEntry(TimelineType type, Instant at, UUID refId, String title, String detail) {
}

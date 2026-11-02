package com.scrooge.crm.engagementoutreach.domain.queue;

import java.time.Instant;
import java.util.UUID;

/**
 * One row of the Agent's queue: a callback the Agent booked. Carries only the client's id; the
 * frontend asks Client Management for anything else about the client.
 *
 * @param itemId the callback's id
 * @param overdue {@code dueAt} is before now
 */
public record QueueItem(UUID itemId, Kind kind, ClientRef client, String whyInQueue, Instant dueAt,
        boolean overdue) {

    /** What the item asks the Agent to do. */
    public enum Kind {
        CALLBACK
    }

    public record ClientRef(UUID clientId) {
    }
}

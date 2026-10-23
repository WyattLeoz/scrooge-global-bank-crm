package com.scrooge.crm.engagementoutreach.domain.event;

/** What a subscriber says about one delivery. */
public enum DeliveryResult {
    /** Done; never send it again. A duplicate the subscriber already had also counts as delivered. */
    DELIVERED,
    /** Try again later, with backoff. */
    RETRY,
    /** Will never succeed (e.g. rejected as invalid): straight to FAILED, the dead-letter state. */
    PERMANENT_FAILURE
}

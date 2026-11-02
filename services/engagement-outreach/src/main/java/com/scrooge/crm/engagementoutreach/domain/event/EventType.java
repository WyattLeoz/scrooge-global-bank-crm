package com.scrooge.crm.engagementoutreach.domain.event;

/**
 * Business events this release publishes through the outbox. Stored as {@code event_type}.
 * Rows from earlier releases may hold other names; delivery reads the stored name, so they still
 * drain.
 */
public enum EventType {
    /** Every attempt logged. */
    ATTEMPT_LOGGED,
    /** An attempt stored with acknowledged rule violations. */
    CONTACT_RULE_OVERRIDDEN,
    /** A DO_NOT_CONTACT attempt closed the client to outreach. */
    CLIENT_OUTREACH_CLOSED
}

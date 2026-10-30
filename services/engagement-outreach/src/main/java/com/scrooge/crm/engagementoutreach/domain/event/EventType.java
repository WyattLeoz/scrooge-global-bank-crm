package com.scrooge.crm.engagementoutreach.domain.event;

/** Business events published through the outbox (spec §12, §12.1). Stored as {@code event_type}. */
public enum EventType {
    /** Every attempt logged. */
    ATTEMPT_LOGGED,
    /** An attempt stored with acknowledged rule violations. */
    CONTACT_RULE_OVERRIDDEN,
    /** Any engagement transition, including the nightly ones. */
    ENGAGEMENT_STATE_CHANGED,
    CLIENT_OUTREACH_CLOSED,
    CLIENT_OUTREACH_REOPENED,
    /** Campaign created, edited or its status changed (admin, step 16). */
    WORKFLOW_CHANGED,
    WORKFLOW_RUN_CHANGED,
    CAMPAIGN_CHANGED
}

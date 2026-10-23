package com.scrooge.crm.engagementoutreach.domain.engagement;

/**
 * Why a client is in their current engagement state. Stored as {@code reason_code} on
 * {@code engagement_transition}.
 */
public enum TransitionReason {
    /** ACTIVE because the relationship is under six months old with no contact yet. Never a transition. */
    RELATIONSHIP_STARTED,
    INACTIVITY_6M,
    INACTIVITY_12M,
    FAILED_CALLS_WHILE_DORMANT,
    CONTACT_REACHED,
    INBOUND_CONTACT,
    DO_NOT_CONTACT,
    CLIENT_DELETED,
    /** Closed by an admin, for DECEASED or ACCOUNT_CLOSED. */
    ADMIN_CLOSED,
    /** Set by the reopen use case itself; the calculator never returns it. */
    ADMIN_REOPENED
}

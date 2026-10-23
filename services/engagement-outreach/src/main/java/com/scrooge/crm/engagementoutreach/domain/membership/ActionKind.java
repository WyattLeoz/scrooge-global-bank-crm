package com.scrooge.crm.engagementoutreach.domain.membership;

/** What kind of contact a queue item or next-best action is (spec §8.4). */
public enum ActionKind {
    /** A callback the client asked for, due by the end of today. */
    CALLBACK,
    /** A SALES campaign call. */
    CAMPAIGN_CALL,
    /** A LIFECYCLE call to a DORMANT client. */
    REACTIVATION,
    /** A LIFECYCLE call to a QUIET (or otherwise drifting) client. */
    CHECK_IN
}

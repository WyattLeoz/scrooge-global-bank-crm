package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

/** What settling one dispatched identity command did to its row. */
public enum IdentityCommandSettlement {

    /** The provider applied the change. */
    COMPLETED,

    /** The user's current CRM state no longer called for the change, so nothing was sent. */
    SUPERSEDED,

    /** A transient failure, or a claim recovered from a dead dispatcher; the command waits for its backoff. */
    RETRY_SCHEDULED,

    /** A terminal provider answer; retained for an operator. */
    FAILED,

    /** This batch no longer owned the claim, so the row was left to whoever does. */
    SKIPPED
}

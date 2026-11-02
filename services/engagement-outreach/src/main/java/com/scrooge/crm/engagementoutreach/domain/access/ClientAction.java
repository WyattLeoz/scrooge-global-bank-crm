package com.scrooge.crm.engagementoutreach.domain.access;

/** What the caller wants to do with a client, as Client Management's access decision names it. */
public enum ClientAction {
    /** Log a contact attempt. */
    RECORD_OUTREACH,
    /** Read the client's attempt history. */
    READ_OUTREACH_HISTORY
}

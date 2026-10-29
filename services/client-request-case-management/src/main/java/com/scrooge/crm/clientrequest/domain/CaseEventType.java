package com.scrooge.crm.clientrequest.domain;

public enum CaseEventType {
    CREATED,
    STATUS_CHANGED,
    EDITED,
    FLAGGED,
    UNFLAGGED,
    /** The category was set automatically; the note says by what and why. */
    CLASSIFIED,
    /** A requirement on the checklist was marked received, not applicable, or pending again. */
    REQUIREMENT_UPDATED,
    /** The agent sent the client a reply from the case. */
    REPLY_SENT,
    /** The client wrote again in the same email thread. */
    CLIENT_REPLIED,
    /** A checked meeting note was added from a meeting with the client. */
    MEETING_NOTE_ADDED,
    /** A meeting note was removed. */
    MEETING_NOTE_REMOVED
}

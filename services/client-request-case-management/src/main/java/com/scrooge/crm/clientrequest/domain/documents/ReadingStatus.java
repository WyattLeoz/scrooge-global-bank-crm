package com.scrooge.crm.clientrequest.domain.documents;

public enum ReadingStatus {
    /** Sent to the document reader; no result yet. */
    READING,
    /** The model read it into fields. */
    READ,
    /** Not a file type or size the model takes; nothing was sent to it. */
    UNSUPPORTED,
    /** Sent, but not a document the model could read: a logo, a blank page, an unreadable scan. */
    UNREADABLE,
    /** The model or the mailbox failed; reading again may work. */
    FAILED
}

package com.scrooge.crm.clientrequest.domain.documents;

public enum ReadingStatus {
    /** Text was read and analysed. */
    READ,
    /** Not a file type or size the reader accepts; nothing was sent to it. */
    UNSUPPORTED,
    /** The reader rejected the file, e.g. a multi-page PDF or a damaged image. */
    UNREADABLE,
    /** The reader or mailbox failed; reading again may work. */
    FAILED
}

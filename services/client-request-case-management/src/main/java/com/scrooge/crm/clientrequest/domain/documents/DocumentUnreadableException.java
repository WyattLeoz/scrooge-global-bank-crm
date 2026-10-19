package com.scrooge.crm.clientrequest.domain.documents;

/** The file is not something the reader accepts; a fixed, non-sensitive reason is carried. */
public class DocumentUnreadableException extends RuntimeException {

    public DocumentUnreadableException(String reason, Throwable cause) {
        super(reason, cause);
    }
}

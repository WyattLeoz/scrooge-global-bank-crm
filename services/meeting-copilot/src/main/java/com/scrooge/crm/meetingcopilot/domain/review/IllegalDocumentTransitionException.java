package com.scrooge.crm.meetingcopilot.domain.review;

import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;

/** Thrown when a review action is attempted from a status that does not permit it. */
public class IllegalDocumentTransitionException extends RuntimeException {

    private final DocumentStatus fromStatus;
    private final String action;

    public IllegalDocumentTransitionException(DocumentStatus fromStatus, String action) {
        super("cannot " + action + " a document in status " + fromStatus);
        this.fromStatus = fromStatus;
        this.action = action;
    }

    public DocumentStatus fromStatus() {
        return fromStatus;
    }

    public String action() {
        return action;
    }
}

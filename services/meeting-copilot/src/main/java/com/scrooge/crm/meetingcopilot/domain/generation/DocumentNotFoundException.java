package com.scrooge.crm.meetingcopilot.domain.generation;

import java.util.UUID;

/** No generated document has this ID. */
public class DocumentNotFoundException extends RuntimeException {

    private final UUID documentId;

    public DocumentNotFoundException(UUID documentId) {
        super("document not found: " + documentId);
        this.documentId = documentId;
    }

    public UUID documentId() {
        return documentId;
    }
}

package com.scrooge.crm.meetingcopilot.domain.generation;

import java.util.UUID;

/**
 * Google rejected or failed the upload. Carries only the document ID - never
 * a token or response body, which may echo credentials.
 */
public class GoogleDocsExportFailedException extends RuntimeException {

    private final UUID documentId;

    public GoogleDocsExportFailedException(UUID documentId, Throwable cause) {
        super("Google Docs export failed for document " + documentId, cause);
        this.documentId = documentId;
    }

    public UUID documentId() {
        return documentId;
    }
}

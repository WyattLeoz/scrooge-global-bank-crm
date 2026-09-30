package com.scrooge.crm.meetingcopilot.domain.generation;

import java.util.UUID;

/** PDF rendering failed - surfaced as a real error, never a silent or fake success (spec point 9). */
public class PdfExportFailedException extends RuntimeException {

    private final UUID documentId;

    public PdfExportFailedException(UUID documentId, Throwable cause) {
        super("PDF export failed for document " + documentId, cause);
        this.documentId = documentId;
    }

    public UUID documentId() {
        return documentId;
    }
}

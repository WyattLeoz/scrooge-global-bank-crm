package com.scrooge.crm.meetingcopilot.domain.generation;

/**
 * The Google Docs connector is switched off
 * ({@code crm.copilot.google-docs.enabled=false}). Naming that keeps the gap
 * visible instead of hiding it behind a generic failure or, worse, a fake
 * success (spec point 8).
 */
public class GoogleDocsExportNotConfiguredException extends RuntimeException {

    public GoogleDocsExportNotConfiguredException() {
        super("Google Docs export is not enabled. Set CRM_COPILOT_GOOGLE_DOCS_ENABLED=true with a refresh token "
                + "for the 'drive.file' scope, or export the PDF instead.");
    }
}

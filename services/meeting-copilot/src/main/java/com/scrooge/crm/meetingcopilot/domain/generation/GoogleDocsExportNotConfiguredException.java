package com.scrooge.crm.meetingcopilot.domain.generation;

/**
 * Google Docs export has no real integration to call - this repo's OAuth
 * configuration has neither the {@code drive.file} nor {@code documents}
 * scope, nor a Docs API client credential (checked against
 * {@code .env.example} at the time this was written). Naming that here
 * keeps the gap visible instead of hiding it behind a generic failure or,
 * worse, a fake success (spec point 8).
 */
public class GoogleDocsExportNotConfiguredException extends RuntimeException {

    public GoogleDocsExportNotConfiguredException() {
        super("Google Docs export requires the 'drive.file' and 'documents' OAuth scopes plus a configured "
                + "Google Docs API client, neither of which is configured yet. Export the PDF instead.");
    }
}

package com.scrooge.crm.meetingcopilot.domain.generation;

/**
 * Exports an already-generated {@link GeneratedDocument} to a destination
 * outside this service. AGENTS.md's layering rule ("api may import domain,
 * never infrastructure") forces this port to exist even though PDF rendering
 * itself is a local library call, not a network boundary - the controller
 * still cannot reach {@code infrastructure/export/} directly.
 *
 * <p>{@link #exportToGoogleDocs} always throws
 * {@link GoogleDocsExportNotConfiguredException} today - no Drive/Docs OAuth
 * scope or client credential exists yet, and this never fakes a successful
 * integration (spec point 8). PDF export is real.
 */
public interface MeetingBriefExportPort {

    /** Renders {@code html} (already built from the document's body) to PDF bytes. */
    byte[] exportToPdf(GeneratedDocument document, String html);

    /**
     * @throws GoogleDocsExportNotConfiguredException always, until Drive/Docs OAuth scopes and a client are configured
     */
    void exportToGoogleDocs(GeneratedDocument document);
}

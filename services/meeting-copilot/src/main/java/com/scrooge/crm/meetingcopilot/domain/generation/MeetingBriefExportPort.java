package com.scrooge.crm.meetingcopilot.domain.generation;

/**
 * Renders an already-generated {@link GeneratedDocument} to PDF. AGENTS.md's
 * layering rule ("api may import domain, never infrastructure") forces this
 * port to exist even though PDF rendering itself is a local library call, not
 * a network boundary - the controller still cannot reach
 * {@code infrastructure/export/} directly. Google Docs export is a separate
 * capability: see {@link GoogleDocsExportPort}.
 */
public interface MeetingBriefExportPort {

    /** Renders {@code html} (already built from the document's body) to PDF bytes. */
    byte[] exportToPdf(GeneratedDocument document, String html);
}

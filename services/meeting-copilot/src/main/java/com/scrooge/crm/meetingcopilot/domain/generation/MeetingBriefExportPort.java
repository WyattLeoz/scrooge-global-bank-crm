package com.scrooge.crm.meetingcopilot.domain.generation;

/**
 * Renders an already-generated {@link GeneratedDocument} to PDF. AGENTS.md's
 * layering rule ("api may import domain, never infrastructure") forces this
 * port to exist even though PDF rendering itself is a local library call, not
 * a network boundary - the controller still cannot reach
 * {@code infrastructure/export/} directly. PDF is the only export: the copilot
 * reads Gmail, Calendar and Zoom and writes to none of them, so a brief never leaves the service
 * except as a file the Agent downloads.
 */
public interface MeetingBriefExportPort {

    /** Renders {@code html} (already built from the document's body) to PDF bytes. */
    byte[] exportToPdf(GeneratedDocument document, String html);
}

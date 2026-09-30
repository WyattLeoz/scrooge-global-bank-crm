package com.scrooge.crm.meetingcopilot.domain.generation;

/**
 * Copies an already-generated {@link GeneratedDocument} into a Google Doc.
 * Crosses a process boundary, so it is a port with an adapter in
 * {@code infrastructure/google/} (AGENTS.md layering). Split from
 * {@link MeetingBriefExportPort} because PDF rendering is a local library call
 * and this is a network call with its own credentials and failure modes.
 */
public interface GoogleDocsExportPort {

    /**
     * @param html the document body already rendered by {@link MeetingBriefHtmlRenderer}
     * @throws GoogleDocsExportNotConfiguredException if the Google Docs connector is switched off
     * @throws GoogleDocsExportFailedException if Google rejects or fails the upload
     */
    GoogleDocsExport exportToGoogleDocs(GeneratedDocument document, String html);
}

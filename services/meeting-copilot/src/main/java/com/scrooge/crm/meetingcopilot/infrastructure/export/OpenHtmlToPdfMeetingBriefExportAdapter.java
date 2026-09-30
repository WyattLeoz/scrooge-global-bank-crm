package com.scrooge.crm.meetingcopilot.infrastructure.export;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExportNotConfiguredException;
import com.scrooge.crm.meetingcopilot.domain.generation.MeetingBriefExportPort;
import com.scrooge.crm.meetingcopilot.domain.generation.PdfExportFailedException;
import java.io.ByteArrayOutputStream;
import org.springframework.stereotype.Component;

/**
 * Real PDF export via openhtmltopdf/PDFBox - pure Java, no native
 * dependencies, Apache 2.0 licensed (AGENTS.md #4: justified in the pom.xml
 * comment next to the dependency). {@link #exportToGoogleDocs} always throws
 * - see {@link GoogleDocsExportNotConfiguredException}'s Javadoc for exactly
 * what is missing - rather than fake a successful integration.
 */
@Component
public class OpenHtmlToPdfMeetingBriefExportAdapter implements MeetingBriefExportPort {

    @Override
    public byte[] exportToPdf(GeneratedDocument document, String html) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.useFastMode();
            builder.withHtmlContent(html, null);
            builder.toStream(out);
            builder.run();
            return out.toByteArray();
        } catch (Exception e) {
            // Broad catch is deliberate: any rendering failure (I/O, malformed
            // HTML, font loading) must surface as the same typed error rather
            // than an unhandled exception - never a silent or partial PDF.
            throw new PdfExportFailedException(document.id(), e);
        }
    }

    @Override
    public void exportToGoogleDocs(GeneratedDocument document) {
        throw new GoogleDocsExportNotConfiguredException();
    }
}

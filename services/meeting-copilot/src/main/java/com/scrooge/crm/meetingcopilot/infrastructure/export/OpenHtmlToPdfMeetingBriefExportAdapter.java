package com.scrooge.crm.meetingcopilot.infrastructure.export;

import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.MeetingBriefExportPort;
import com.scrooge.crm.meetingcopilot.domain.generation.PdfExportFailedException;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Real PDF export via openhtmltopdf/PDFBox - pure Java, no native
 * dependencies, Apache 2.0 licensed (AGENTS.md #4: justified in the pom.xml
 * comment next to the dependency).
 *
 * <p>The HTML is parsed as XML, so it must be well-formed (see
 * {@code MeetingBriefHtmlRenderer}). The engine's built-in fonts cannot draw
 * characters outside Windows-1252 (an arrow becomes '#'), so DejaVu Sans is
 * bundled under {@code /fonts} and embedded - only the glyphs a document uses.
 */
@Component
public class OpenHtmlToPdfMeetingBriefExportAdapter implements MeetingBriefExportPort {

    private static final Logger log = LoggerFactory.getLogger(OpenHtmlToPdfMeetingBriefExportAdapter.class);

    /** The family name the renderer's CSS asks for. */
    private static final String FONT_FAMILY = "DejaVu Sans";
    private static final String FONT_RESOURCE = "/fonts/DejaVuSans.ttf";
    private static final int REGULAR_WEIGHT = 400;

    @Override
    public byte[] exportToPdf(GeneratedDocument document, String html) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.useFastMode();
            builder.useFont(OpenHtmlToPdfMeetingBriefExportAdapter::bundledFont, FONT_FAMILY, REGULAR_WEIGHT,
                    BaseRendererBuilder.FontStyle.NORMAL, true);
            builder.withHtmlContent(html, null);
            builder.toStream(out);
            builder.run();
            return out.toByteArray();
        } catch (Exception e) {
            // Broad catch is deliberate: any rendering failure (I/O, malformed
            // HTML, font loading) must surface as the same typed error rather
            // than an unhandled exception - never a silent or partial PDF.
            // Log the classes only: a parser or font error's message can quote the document.
            log.warn("PDF rendering failed for document {}: {} (root cause {})",
                    document.id(), e.getClass().getSimpleName(), rootCause(e).getClass().getSimpleName());
            throw new PdfExportFailedException(document.id(), e);
        }
    }

    private static InputStream bundledFont() {
        InputStream font = OpenHtmlToPdfMeetingBriefExportAdapter.class.getResourceAsStream(FONT_RESOURCE);
        if (font == null) {
            throw new IllegalStateException("the bundled PDF font is missing from the classpath");
        }
        return font;
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause;
    }
}

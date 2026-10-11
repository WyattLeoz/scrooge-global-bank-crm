package com.scrooge.crm.meetingcopilot.infrastructure.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.MeetingBriefHtmlRenderer;
import com.scrooge.crm.meetingcopilot.domain.generation.PdfExportFailedException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * Spec point 9, forced: PDF export must produce a real, valid PDF - never a
 * fake success. PDF is the only export.
 */
class OpenHtmlToPdfMeetingBriefExportAdapterTest {

    private final OpenHtmlToPdfMeetingBriefExportAdapter adapter = new OpenHtmlToPdfMeetingBriefExportAdapter();

    private static GeneratedDocument document() {
        return GeneratedDocument.generate(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                DocumentKind.MEETING_BRIEF, DocumentStatus.READY_FOR_REVIEW, "body", Instant.now());
    }

    @Test
    void exportToPdfProducesARealNonEmptyPdf() {
        byte[] pdf = adapter.exportToPdf(document(), "<html><body><h1>Meeting Brief</h1><p>Some content.</p></body></html>");

        assertThat(pdf).isNotEmpty();
        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
    }

    /** What the model really writes: the two Markdown shapes the renderer understands, plus the characters that broke or would break a PDF. */
    private static final String REALISTIC_BRIEF = """
            ## Client Overview
            Long-standing client; prefers "short" emails & quick calls.

            ## Recent Developments
            - Asked to move about SGD 20,000 from savings → a 12-month fixed deposit
            - Rates quoted: 3.1% < 3.4% (revised)
            - Her note ends mid-sentence: "Also, I've…"

            ## Suggested Questions
            - Which account should the transfer come from?
            """;

    @Test
    void aRealBriefFromTheRendererExportsToAPdfWithAllItsText() throws IOException {
        // The hand-written HTML above never went through the renderer, which is how an unclosed <meta> reached production.
        String html = MeetingBriefHtmlRenderer.toHtml("Meeting Brief – Amelia Tan", REALISTIC_BRIEF);

        byte[] pdf = adapter.exportToPdf(document(), html);

        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        try (PDDocument parsed = Loader.loadPDF(pdf)) {
            String text = new PDFTextStripper().getText(parsed).replaceAll("\\s+", " ");
            assertThat(text).contains(
                    "Meeting Brief – Amelia Tan", "Client Overview", "Recent Developments", "Suggested Questions",
                    "prefers \"short\" emails & quick calls",
                    "from savings → a 12-month fixed deposit",
                    "3.1% < 3.4% (revised)",
                    "Also, I've…",
                    "Which account should the transfer come from?");
            assertThat(text).as("a character the font cannot draw must not be swapped for a placeholder").doesNotContain("#");
            assertThat(fontNames(parsed)).as("the arrow comes from the bundled face").anyMatch(name -> name.contains("DejaVuSans"));
        }
    }

    @Test
    void aBriefContainingXmlInvalidCharactersStillExportsToAPdf() throws IOException {
        // A NUL / ESC / lone surrogate in model or email text used to make the XML parse - and so the export - fail.
        String html = MeetingBriefHtmlRenderer.toHtml("Meeting Brief\u0000",
                "## Notes\n- Rates\u0001 quoted\u000B: 3.1%\u001B\n- Lone surrogate \uD800 here￾");

        byte[] pdf = adapter.exportToPdf(document(), html);

        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        try (PDDocument parsed = Loader.loadPDF(pdf)) {
            String text = new PDFTextStripper().getText(parsed).replaceAll("\\s+", " ");
            assertThat(text).contains("Meeting Brief", "Rates quoted: 3.1%", "Lone surrogate here");
        }
    }

    @Test
    void unclosedMarkupFailsWithTheTypedErrorAndNeverAPartialPdf() {
        // The old renderer output: the PDF engine reads XML, so this cannot be exported.
        String html = "<html><head><meta charset=\"utf-8\"></head><body><p>Some content.</p></body></html>";

        assertThatThrownBy(() -> adapter.exportToPdf(document(), html)).isInstanceOf(PdfExportFailedException.class);
    }

    @Test
    void aFailureIsLoggedAsClassesOnlyNeverTheDocumentText() {
        Logger logger = (Logger) LoggerFactory.getLogger(OpenHtmlToPdfMeetingBriefExportAdapter.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        GeneratedDocument document = document();
        try {
            assertThatThrownBy(() -> adapter.exportToPdf(document,
                    "<html><head><meta charset=\"utf-8\"></head><body><p>PLANTED-BRIEF-TEXT</p></body></html>"))
                    .isInstanceOf(PdfExportFailedException.class);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).hasSize(1);
        String line = appender.list.get(0).getFormattedMessage();
        assertThat(line).contains(document.id().toString()).contains("SAXParseException");
        assertThat(line).as("no brief text and no parser message in the log").doesNotContain("PLANTED-BRIEF-TEXT").doesNotContain("must be terminated");
    }

    private static List<String> fontNames(PDDocument document) throws IOException {
        List<String> names = new ArrayList<>();
        for (PDPage page : document.getPages()) {
            PDResources resources = page.getResources();
            for (COSName name : resources.getFontNames()) {
                names.add(resources.getFont(name).getName());
            }
        }
        return names;
    }
}

package com.scrooge.crm.meetingcopilot.infrastructure.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExportNotConfiguredException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Spec points 8 and 9, forced: PDF export must produce a real, valid PDF -
 * never a fake success - and Google Docs export must never fake one either.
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

    @Test
    void exportToGoogleDocsAlwaysFailsHonestlyRatherThanFakingSuccess() {
        assertThatThrownBy(() -> adapter.exportToGoogleDocs(document()))
                .isInstanceOf(GoogleDocsExportNotConfiguredException.class)
                .hasMessageContaining("drive.file");
    }
}

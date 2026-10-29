package com.scrooge.crm.clientrequest.domain.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ReaderResultTest {

    @Test
    void aReadDocumentBecomesAnExtractionWithNoRequestedChange() {
        ReaderResult result = ReaderResult.parse("""
            {"bucket": "docs", "key": "cases/c1/a1", "model": "nova-pro", "readAt": "2026-10-24T09:00:00+00:00", "status": "READ",
             "extraction": {"kind": "UTILITY_BILL", "issuer": "SP Group", "names": ["Tan Wei Ming"], "address": "Blk 412",
               "issueDate": "2026-09-30", "expiryDate": null, "periodFrom": "2026-09-01", "periodTo": "2026-09-30",
               "transactions": [{"date": "2026-09-03", "description": "Water", "amount": "-45.90"}, {"date": null, "description": null, "amount": null}],
               "foundAt": {"names": "page 1, top left"}}}""");

        assertThat(result.key()).isEqualTo("cases/c1/a1");
        assertThat(result.status()).isEqualTo(ReadingStatus.READ);
        assertThat(result.model()).isEqualTo("nova-pro");
        Extraction read = result.extraction();
        assertThat(read.kind()).isEqualTo(DocumentKind.UTILITY_BILL);
        assertThat(read.names()).containsExactly("Tan Wei Ming");
        assertThat(read.issueDate()).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(read.expiryDate()).isNull();
        assertThat(read.transactions().getFirst()).isEqualTo(new Extraction.Line(LocalDate.of(2026, 9, 3), "Water", new BigDecimal("-45.90")));
        assertThat(read.transactions().get(1)).isEqualTo(new Extraction.Line(null, null, null));
        assertThat(read.foundAt()).containsEntry("names", "page 1, top left");
        assertThat(read.requestedAddress()).isNull();
        assertThat(read.requestedName()).isNull();
    }

    @Test
    void warningsAreKeptOnceEachAndUnknownCodesLeftOut() {
        ReaderResult result = ReaderResult.parse("""
            {"key": "cases/c1/a1", "status": "READ", "extraction": {"kind": "PASSPORT", "names": ["Tan Wei Ming"],
               "warnings": ["INSTRUCTIONS", "SOMETHING_NEW", "future_date", "INSTRUCTIONS", 7]}}""");
        assertThat(result.extraction().warnings()).containsExactly(ReadingWarning.INSTRUCTIONS, ReadingWarning.FUTURE_DATE);
        assertThat(ReaderResult.parse("""
            {"key": "cases/c1/a1", "status": "READ", "extraction": {"kind": "PASSPORT"}}""").extraction().warnings()).isEmpty();
    }

    @Test
    void storedReadingsKeepTheirWarningsAndOlderOnesHaveNone() throws Exception {
        Extraction read = ReaderResult.parse("""
            {"key": "k", "status": "READ", "extraction": {"kind": "ID_CARD", "warnings": ["ONE_SIDE"]}}""").extraction();
        AttachmentReading reading = new AttachmentReading(java.util.UUID.randomUUID());
        reading.read(read, null, java.util.List.of(), "nova-pro", java.time.Instant.parse("2026-10-29T00:00:00Z"));
        assertThat(reading.extraction().orElseThrow().warnings()).containsExactly(ReadingWarning.ONE_SIDE);

        // A reading stored by the previous release has no warnings field.
        var field = AttachmentReading.class.getDeclaredField("extractionJson");
        field.setAccessible(true);
        field.set(reading, "{\"kind\":\"ID_CARD\",\"names\":[],\"transactions\":[],\"foundAt\":{}}");
        assertThat(reading.extraction().orElseThrow().warnings()).isEmpty();

        // And the previous release, which reads with the same settings, skips a field it does not know, such as warnings.
        field.set(reading, "{\"kind\":\"ID_CARD\",\"fieldFromALaterRelease\":[\"X\"]}");
        assertThat(reading.extraction().orElseThrow().kind()).isEqualTo(DocumentKind.ID_CARD);
    }

    @Test
    void aFileNotReadHasOnlyItsReason() {
        ReaderResult result = ReaderResult.parse("""
            {"key": "cases/c1/a2", "status": "UNSUPPORTED", "detail": "Only PDF, PNG, JPEG, WebP and GIF files are read", "model": "nova-pro"}""");
        assertThat(result.status()).isEqualTo(ReadingStatus.UNSUPPORTED);
        assertThat(result.extraction()).isNull();
        assertThat(result.detail()).startsWith("Only PDF");
    }

    @Test
    void anythingElseIsRefused() {
        assertThatThrownBy(() -> ReaderResult.parse("not json")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReaderResult.parse("{\"status\": \"MAYBE\"}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReaderResult.parse("{\"status\": \"READ\", \"extraction\": {\"kind\": \"SELFIE\"}}"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}

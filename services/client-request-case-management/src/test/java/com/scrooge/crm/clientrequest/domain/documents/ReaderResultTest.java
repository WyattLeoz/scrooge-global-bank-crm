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

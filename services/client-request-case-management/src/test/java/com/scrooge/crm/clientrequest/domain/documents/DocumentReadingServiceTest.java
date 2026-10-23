package com.scrooge.crm.clientrequest.domain.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.mailbox.GmailPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DocumentReadingServiceTest {

    private final GmailPort gmail = mock(GmailPort.class);
    private final AttachmentReadingRepository readings = mock(AttachmentReadingRepository.class);

    private DocumentReadingService service(DocumentModelPort model) {
        return new DocumentReadingService(new DocumentExtractor(model), gmail, readings, Clock.fixed(Instant.parse("2026-10-19T00:00:00Z"), ZoneOffset.UTC));
    }

    @BeforeEach
    void setUp() {
        when(readings.findById(any())).thenReturn(Optional.empty());
        when(readings.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(gmail.attachment("token", "gm-1", "att-1")).thenReturn(new byte[] {1, 2, 3});
    }

    private static CaseAttachment attachment(String name, String type, long size) {
        CaseAttachment attachment = new CaseAttachment(UUID.randomUUID(), "gm-1", new MailMessage.Attachment("att-1", name, type, size), Instant.EPOCH);
        org.springframework.test.util.ReflectionTestUtils.setField(attachment, "id", UUID.randomUUID());
        return attachment;
    }

    static final String PASSPORT = """
        {"kind": "PASSPORT", "issuer": "Republic of Examplia", "names": ["TAN WEI MING"], "expiryDate": "2031-04-01",
         "foundAt": {"names": "top left"}}""";

    @Test
    void aReadDocumentKeepsItsFieldsAndTheChecklistItemItIsEvidenceFor() {
        var model = new DocumentExtractorTest.Scripted(PASSPORT);
        AttachmentReading reading = service(model).read(attachment("passport.jpg", "image/jpeg", 2000), RequestCategory.PERSONAL_DETAILS_CHANGE,
            "My ID", "Attached.", "Tan Wei Ming", "token");

        assertThat(reading.status()).isEqualTo(ReadingStatus.READ);
        assertThat(reading.kind()).isEqualTo(DocumentKind.PASSPORT);
        assertThat(reading.documentType()).isEqualTo(DocumentType.IDENTITY);
        assertThat(reading.suggestedRequirement()).isEqualTo(RequirementCode.IDENTITY_DOCUMENT);
        assertThat(reading.model()).isEqualTo("test-model");
        Extraction stored = reading.extraction().orElseThrow();
        assertThat(stored.names()).containsExactly("TAN WEI MING");
        assertThat(stored.expiryDate()).isEqualTo(LocalDate.of(2031, 4, 1));
        assertThat(stored.foundAt()).containsEntry("names", "top left");
        assertThat(model.instructions.getFirst()).contains("Subject: My ID");
        // What the lake gets: each rule's outcome, and no values.
        assertThat(reading.checkOutcomes()).isEqualTo("{\"kind\":\"PASS\",\"name\":\"PASS\",\"expiry\":\"PASS\"}");
    }

    @Test
    void unsupportedTypesAndLargeFilesAreNeverFetchedOrSent() {
        var model = new DocumentExtractorTest.Scripted();
        AttachmentReading word = service(model).read(attachment("letter.docx", "application/vnd.openxmlformats", 2000), RequestCategory.GENERAL_ENQUIRY, "s", "b", "Tan Wei Ming", "token");
        AttachmentReading huge = service(model).read(attachment("scan.pdf", "application/pdf", 50_000_000), RequestCategory.GENERAL_ENQUIRY, "s", "b", "Tan Wei Ming", "token");
        AttachmentReading tiff = service(model).read(attachment("scan.tiff", "image/tiff", 2000), RequestCategory.GENERAL_ENQUIRY, "s", "b", "Tan Wei Ming", "token");
        assertThat(word.status()).isEqualTo(ReadingStatus.UNSUPPORTED);
        assertThat(huge.detail()).startsWith("Too large to read");
        assertThat(tiff.status()).isEqualTo(ReadingStatus.UNSUPPORTED);
        verify(gmail, never()).attachment(any(), any(), any());
        assertThat(model.instructions).isEmpty();
    }

    @Test
    void aFileNamedLikeAPdfIsReadEvenWithAGenericType() {
        var model = new DocumentExtractorTest.Scripted(PASSPORT);
        service(model).read(attachment("bill.PDF", "application/octet-stream", 2000), RequestCategory.PERSONAL_DETAILS_CHANGE, "s", "b", "Tan Wei Ming", "token");
        assertThat(model.types).containsExactly("application/pdf");
    }

    @Test
    void somethingThatIsNotADocumentIsUnreadableAndAnOutageCanBeRetried() {
        AttachmentReading logo = service(new DocumentExtractorTest.Scripted("{\"kind\": \"UNREADABLE\"}"))
            .read(attachment("logo.png", "image/png", 2000), RequestCategory.GENERAL_ENQUIRY, "s", "b", "Tan Wei Ming", "token");
        assertThat(logo.status()).isEqualTo(ReadingStatus.UNREADABLE);
        assertThat(logo.suggestedRequirement()).isNull();

        AttachmentReading down = service(new DocumentExtractorTest.Scripted(new IllegalStateException("throttled")))
            .read(attachment("bill.pdf", "application/pdf", 2000), RequestCategory.GENERAL_ENQUIRY, "s", "b", "Tan Wei Ming", "token");
        assertThat(down.status()).isEqualTo(ReadingStatus.FAILED);
        assertThat(down.extraction()).isEmpty();
    }

    @Test
    void aRevokedMailboxStillPropagates() {
        when(gmail.attachment(any(), any(), any())).thenThrow(new MailboxException.Revoked(null));
        assertThatThrownBy(() -> service(new DocumentExtractorTest.Scripted())
            .read(attachment("bill.pdf", "application/pdf", 2000), RequestCategory.GENERAL_ENQUIRY, "s", "b", "Tan Wei Ming", "token"))
            .isInstanceOf(MailboxException.Revoked.class);
    }
}

package com.scrooge.crm.clientrequest.domain.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.mailbox.GmailPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DocumentReadingServiceTest {

    private final TextReaderPort reader = mock(TextReaderPort.class);
    private final GmailPort gmail = mock(GmailPort.class);
    private final AttachmentReadingRepository readings = mock(AttachmentReadingRepository.class);
    private final DocumentReadingService service = new DocumentReadingService(reader, gmail, readings,
        Clock.fixed(Instant.parse("2026-10-19T00:00:00Z"), ZoneOffset.UTC), 5L * 1024 * 1024);

    @BeforeEach
    void setUp() {
        when(readings.findById(any())).thenReturn(Optional.empty());
        when(readings.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static CaseAttachment attachment(String name, String type, long size) {
        CaseAttachment attachment = new CaseAttachment(UUID.randomUUID(), "gm-1", new MailMessage.Attachment("att-1", name, type, size), Instant.EPOCH);
        org.springframework.test.util.ReflectionTestUtils.setField(attachment, "id", UUID.randomUUID());
        return attachment;
    }

    @Test
    void readsAndAnalysesASupportedFile() {
        when(gmail.attachment("token", "gm-1", "att-1")).thenReturn(new byte[] {1, 2, 3});
        when(reader.readText(any())).thenReturn("REPUBLIC OF SINGAPORE\nIDENTITY CARD NO. S1234567D");

        AttachmentReading reading = service.read(attachment("nric.jpg", "image/jpeg", 2000), RequestCategory.PERSONAL_DETAILS_CHANGE, "token");

        assertThat(reading.status()).isEqualTo(ReadingStatus.READ);
        assertThat(reading.documentType()).isEqualTo(DocumentType.IDENTITY);
        assertThat(reading.suggestedRequirement()).isEqualTo(RequirementCode.IDENTITY_DOCUMENT);
        assertThat(reading.fieldsJson()).contains("S****567D").doesNotContain("S1234567D");
    }

    @Test
    void unsupportedTypesAndLargeFilesAreNeverSent() {
        AttachmentReading word = service.read(attachment("letter.docx", "application/vnd.openxmlformats", 2000), RequestCategory.GENERAL_ENQUIRY, "token");
        AttachmentReading huge = service.read(attachment("scan.pdf", "application/pdf", 50L * 1024 * 1024), RequestCategory.GENERAL_ENQUIRY, "token");

        assertThat(word.status()).isEqualTo(ReadingStatus.UNSUPPORTED);
        assertThat(huge.status()).isEqualTo(ReadingStatus.UNSUPPORTED);
        verifyNoInteractions(gmail, reader);
    }

    @Test
    void aFileTheReaderRejectsIsMarkedUnreadable() {
        when(gmail.attachment(any(), any(), any())).thenReturn(new byte[] {1});
        when(reader.readText(any())).thenThrow(new DocumentUnreadableException("PDFs must have one page", null));

        AttachmentReading reading = service.read(attachment("statement.pdf", "application/pdf", 2000), RequestCategory.TRANSACTION_DISPUTE, "token");

        assertThat(reading.status()).isEqualTo(ReadingStatus.UNREADABLE);
        assertThat(reading.detail()).contains("one page");
    }

    @Test
    void aReaderOutageIsRecordedAsFailedSoItCanBeRetried() {
        when(gmail.attachment(any(), any(), any())).thenReturn(new byte[] {1});
        when(reader.readText(any())).thenThrow(new IllegalStateException("throttled"));

        assertThat(service.read(attachment("a.png", "image/png", 10), RequestCategory.GENERAL_ENQUIRY, "token").status())
            .isEqualTo(ReadingStatus.FAILED);
    }

    @Test
    void aRevokedMailboxStillPropagates() {
        when(gmail.attachment(any(), any(), any())).thenThrow(new MailboxException.Revoked(null));

        assertThatThrownBy(() -> service.read(attachment("a.png", "image/png", 10), RequestCategory.GENERAL_ENQUIRY, "token"))
            .isInstanceOf(MailboxException.Revoked.class);
    }

    @Test
    void aFileNamedLikeAnImageIsReadEvenWithAGenericType() {
        when(gmail.attachment(any(), any(), any())).thenReturn(new byte[] {1});
        when(reader.readText(any())).thenReturn("hello");

        assertThat(service.read(attachment("photo.JPG", "application/octet-stream", 10), RequestCategory.GENERAL_ENQUIRY, "token").status())
            .isEqualTo(ReadingStatus.READ);
    }
}

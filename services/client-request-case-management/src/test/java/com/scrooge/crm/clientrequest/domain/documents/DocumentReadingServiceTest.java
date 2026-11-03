package com.scrooge.crm.clientrequest.domain.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.CaseAttachmentRepository;
import com.scrooge.crm.clientrequest.domain.CaseMessage;
import com.scrooge.crm.clientrequest.domain.CaseMessageRepository;
import com.scrooge.crm.clientrequest.domain.Classification;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCaseRepository;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.mailbox.GmailPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class DocumentReadingServiceTest {

    static final Instant NOW = Instant.parse("2026-10-19T00:00:00Z");

    /** Records what was stored and asked for. */
    static final class FakePipeline implements DocumentPipelinePort {
        final Map<String, byte[]> stored = new java.util.HashMap<>();
        final List<String> types = new ArrayList<>();
        final List<String> readAgain = new ArrayList<>();
        RuntimeException failure;

        public boolean isEnabled() { return true; }

        public void store(String key, byte[] content, String mimeType) {
            if (failure != null) throw failure;
            stored.put(key, content);
            types.add(mimeType);
        }

        public Optional<byte[]> content(String key) { return Optional.ofNullable(stored.get(key)); }

        public boolean exists(String key) { return stored.containsKey(key); }

        public void readAgain(String key) { readAgain.add(key); }

        public void delete(String key) { stored.remove(key); }

        public List<Result> results() { return List.of(); }

        public void done(Result result) { }
    }

    private final FakePipeline pipeline = new FakePipeline();
    private final GmailPort gmail = mock(GmailPort.class);
    private final AttachmentReadingRepository readings = mock(AttachmentReadingRepository.class);
    private final CaseAttachmentRepository attachments = mock(CaseAttachmentRepository.class);
    private final RequestCaseRepository cases = mock(RequestCaseRepository.class);
    private final CaseMessageRepository messages = mock(CaseMessageRepository.class);
    private final com.scrooge.crm.clientrequest.domain.AuditTrail audit = mock(com.scrooge.crm.clientrequest.domain.AuditTrail.class);
    private final DocumentReadingService service = new DocumentReadingService(pipeline, gmail, readings, attachments, cases, messages,
        new RequestedChanges(null), audit, Clock.fixed(NOW, ZoneOffset.UTC));

    private final RequestCase requestCase = RequestCase.fromEmail("CASE-2026-1", "Tan Wei Ming", "CLI-1", "wm@example.com", "New address",
        "Please update my address.", "gm-0", "t-1", NOW, new Classification(RequestCategory.PERSONAL_DETAILS_CHANGE, 0.9, "", "test", false),
        java.util.UUID.randomUUID(), NOW);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(requestCase, "id", UUID.randomUUID());
        when(cases.findById(requestCase.id())).thenReturn(Optional.of(requestCase));
        when(readings.findById(any())).thenReturn(Optional.empty());
        when(readings.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(gmail.attachment("token", "gm-1", "att-1")).thenReturn(new byte[] {1, 2, 3});
    }

    private CaseAttachment attachment(String name, String type, long size) {
        CaseAttachment attachment = new CaseAttachment(requestCase.id(), "gm-1", new MailMessage.Attachment("att-1", name, type, size), NOW);
        ReflectionTestUtils.setField(attachment, "id", UUID.randomUUID());
        when(attachments.findById(attachment.id())).thenReturn(Optional.of(attachment));
        return attachment;
    }

    private static String key(CaseAttachment attachment) {
        return "cases/" + attachment.caseId() + "/" + attachment.id();
    }

    @Test
    void aNewAttachmentIsCopiedFromGmailIntoTheBucketAndAwaitsItsReading() {
        CaseAttachment passport = attachment("passport.JPG", "application/octet-stream", 2000);
        AttachmentReading reading = service.read(passport, () -> "token");

        assertThat(reading.status()).isEqualTo(ReadingStatus.READING);
        assertThat(passport.storedKey()).isEqualTo(key(passport));
        assertThat(pipeline.stored.get(key(passport))).containsExactly(1, 2, 3);
        assertThat(pipeline.types).containsExactly("image/jpeg");  // from the file name when Gmail does not say
        assertThat(pipeline.readAgain).isEmpty();  // storing it queues the read
        verify(attachments).save(passport);
        verify(audit).caseAction(com.scrooge.crm.clientrequest.domain.AuditTrail.DOCUMENT_READ_REQUESTED, passport.caseId(), "system", null, null);
    }

    @Test
    void aReadTheAgentAsksForIsAuditedAsTheirs() {
        CaseAttachment bill = attachment("bill.pdf", "application/pdf", 2000);

        service.read(bill, "agent-1", () -> "token");

        verify(audit).caseAction(com.scrooge.crm.clientrequest.domain.AuditTrail.DOCUMENT_READ_REQUESTED, bill.caseId(), "agent-1", null, null);
    }

    @Test
    void readingAgainUsesTheStoredFileWithoutGmail() {
        CaseAttachment passport = attachment("passport.jpg", "image/jpeg", 2000);
        passport.stored(key(passport));
        pipeline.stored.put(key(passport), new byte[] {1});
        assertThat(service.read(passport, () -> { throw new MailboxException.NotConnected(); }).status()).isEqualTo(ReadingStatus.READING);
        assertThat(pipeline.readAgain).containsExactly(key(passport));
        verifyNoInteractions(gmail);
    }

    @Test
    void aStoredFileDeletedAfterItsRetentionIsCopiedInAgainFromGmail() {
        CaseAttachment bill = attachment("bill.pdf", "application/pdf", 2000);
        bill.stored(key(bill));  // in the bucket once, gone now
        assertThat(service.read(bill, () -> "token").status()).isEqualTo(ReadingStatus.READING);
        assertThat(pipeline.stored.get(key(bill))).containsExactly(1, 2, 3);
        assertThat(pipeline.readAgain).isEmpty();
    }

    @Test
    void unsupportedTypesAndLargeFilesAreNeverFetchedOrStored() {
        assertThat(service.read(attachment("letter.docx", "application/vnd.openxmlformats", 2000), () -> "token").status())
            .isEqualTo(ReadingStatus.UNSUPPORTED);
        assertThat(service.read(attachment("scan.pdf", "application/pdf", 50_000_000), () -> "token").detail()).startsWith("Too large to read");
        verify(gmail, never()).attachment(any(), any(), any());
        assertThat(pipeline.stored).isEmpty();
        verifyNoInteractions(audit);  // nothing was sent for reading
    }

    @Test
    void aStorageFailureSaysTryAgainButARevokedMailboxPropagates() {
        pipeline.failure = new IllegalStateException("S3 down");
        AttachmentReading failed = service.read(attachment("bill.pdf", "application/pdf", 2000), () -> "token");
        assertThat(failed.status()).isEqualTo(ReadingStatus.FAILED);
        assertThat(failed.detail()).contains("try again");

        when(gmail.attachment("gone", "gm-1", "att-1")).thenThrow(new MailboxException.Revoked(null));
        assertThatThrownBy(() -> service.read(attachment("bill.pdf", "application/pdf", 2000), () -> "gone")).isInstanceOf(MailboxException.Revoked.class);
    }

    @Test
    void aReadingThatComesBackIsCheckedAndKeptWithTheChecklistItemItIsEvidenceFor() {
        CaseAttachment passport = attachment("passport.jpg", "image/jpeg", 2000);
        service.apply(ReaderResult.parse("""
            {"key": "%s", "status": "READ", "model": "nova-pro",
             "extraction": {"kind": "PASSPORT", "names": ["TAN WEI MING"], "expiryDate": "2031-04-01", "foundAt": {"names": "top left"}}}"""
            .formatted(key(passport))));

        var saved = org.mockito.ArgumentCaptor.forClass(AttachmentReading.class);
        verify(readings).save(saved.capture());
        AttachmentReading reading = saved.getValue();
        assertThat(reading.attachmentId()).isEqualTo(passport.id());
        assertThat(reading.status()).isEqualTo(ReadingStatus.READ);
        assertThat(reading.kind()).isEqualTo(DocumentKind.PASSPORT);
        assertThat(reading.suggestedRequirement()).isEqualTo(RequirementCode.IDENTITY_DOCUMENT);
        assertThat(reading.model()).isEqualTo("nova-pro");
        assertThat(reading.extraction().orElseThrow().foundAt()).containsEntry("names", "top left");
        // What the lake gets: each rule's outcome, and no values.
        assertThat(reading.checkOutcomes()).isEqualTo("{\"kind\":\"PASS\",\"name\":\"PASS\",\"expiry\":\"PASS\"}");
        // The audit record has the outcome only: no name, date or document text.
        verify(audit).caseAction(com.scrooge.crm.clientrequest.domain.AuditTrail.DOCUMENT_CHECKED, requestCase, "system", null, "CHECKS_PASSED");
    }

    @Test
    void theRequestedChangeIsTakenFromTheReplyThatCarriedTheFile() {
        CaseAttachment bill = attachment("bill.pdf", "application/pdf", 2000);
        when(messages.findByCaseIdOrderByOccurredAtAsc(requestCase.id())).thenReturn(List.of(CaseMessage.inbound(requestCase.id(),
            new MailMessage("gm-1", "t-1", null, "wm@example.com", "Tan Wei Ming", "agent@bank.example", "Re: New address",
                "Here is my bill. I moved to Blk 412 Bedok North Ave 2 #05-118, 460412.", NOW, List.of()))));
        service.apply(ReaderResult.parse("""
            {"key": "%s", "status": "READ", "model": "nova-pro",
             "extraction": {"kind": "UTILITY_BILL", "names": ["TAN WEI MING"], "address": "Blk 412 Bedok North Ave 2 #05-118 Singapore 460412",
                            "issueDate": "2026-10-01"}}""".formatted(key(bill))));

        var saved = org.mockito.ArgumentCaptor.forClass(AttachmentReading.class);
        verify(readings).save(saved.capture());
        assertThat(saved.getValue().extraction().orElseThrow().requestedAddress()).isEqualTo("#05-118, Singapore 460412");
    }

    @Test
    void aFileTheReaderCouldNotReadKeepsItsReasonAndUnknownFilesAreIgnored() {
        CaseAttachment zip = attachment("bill.pdf", "application/pdf", 2000);
        service.apply(ReaderResult.parse("""
            {"key": "%s", "status": "FAILED", "detail": "The document could not be read just now. Try again shortly."}""".formatted(key(zip))));
        var saved = org.mockito.ArgumentCaptor.forClass(AttachmentReading.class);
        verify(readings).save(saved.capture());
        assertThat(saved.getValue().status()).isEqualTo(ReadingStatus.FAILED);
        assertThat(saved.getValue().detail()).contains("Try again shortly");
        verify(audit).caseAction(com.scrooge.crm.clientrequest.domain.AuditTrail.DOCUMENT_CHECKED, requestCase, "system", null, "NOT_READ_FAILED");

        // Another case's id in the key, a key outside cases/, and a malformed key are all ignored.
        for (String key : List.of("cases/" + UUID.randomUUID() + "/" + zip.id(), "onboarding/" + zip.id(), "cases/nonsense")) {
            service.apply(new ReaderResult(key, ReadingStatus.FAILED, null, "x", null));
        }
        verify(readings).save(any());  // still only the one
    }

    @Test
    void readingsWithNoResultInTimeAreMarkedFailedOnlyIfStillWaiting() {
        when(readings.expireWaiting(ReadingStatus.READING, ReadingStatus.FAILED, DocumentReadingService.STALE_DETAIL,
            NOW.minus(DocumentReadingService.STALE), NOW)).thenReturn(2);
        assertThat(service.expireStale()).isEqualTo(2);
        assertThat(DocumentReadingService.STALE).isGreaterThan(Duration.ofMinutes(25));  // the reader's 5 deliveries, 5 minutes apart
    }

    @Test
    void aStoredFileIsDownloadedFromTheBucketAndOtherwiseFromGmail() {
        CaseAttachment stored = attachment("bill.pdf", "application/pdf", 2000);
        stored.stored(key(stored));
        pipeline.stored.put(key(stored), new byte[] {9});
        assertThat(service.content(stored, () -> { throw new MailboxException.NotConnected(); })).containsExactly(9);

        assertThat(service.content(attachment("old.pdf", "application/pdf", 2000), () -> "token")).containsExactly(1, 2, 3);
    }

    @Test
    void aStoredFileDeletedAfterItsRetentionIsDownloadedFromGmailAndForgotten() {
        CaseAttachment gone = attachment("bill.pdf", "application/pdf", 2000);
        gone.stored(key(gone));
        assertThat(service.content(gone, () -> "token")).containsExactly(1, 2, 3);
        assertThat(gone.storedKey()).isNull();
        verify(attachments).save(gone);
    }
}

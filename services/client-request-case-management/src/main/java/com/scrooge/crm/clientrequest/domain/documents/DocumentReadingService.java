package com.scrooge.crm.clientrequest.domain.documents;

import com.scrooge.crm.clientrequest.domain.AuditTrail;
import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.CaseAttachmentRepository;
import com.scrooge.crm.clientrequest.domain.CaseMessageRepository;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCaseRepository;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.context.TransactionInsights;
import com.scrooge.crm.clientrequest.domain.mailbox.GmailPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Has attachments read by the document reader (lambdas/document-reader). {@link #read} copies the file from the agent's
 * Gmail into the documents bucket, which queues a read, and marks the reading READING. {@link #apply} takes the result
 * when it comes back: it adds the change the client asks for from their email, runs the checks and stores the reading.
 *
 * <p>Never throws for a bad or unreadable file: the outcome is stored as the reading's status, so intake and the case
 * page carry on. Mailbox failures that mean the agent must reconnect still propagate.
 */
@Service
public class DocumentReadingService {

    private static final Logger log = LoggerFactory.getLogger(DocumentReadingService.class);

    /** File types the reader takes, and the largest of each (Bedrock's per-file limits). */
    public static final Map<String, Long> SUPPORTED = Map.of(
        "application/pdf", 4_500_000L, "image/png", 3_750_000L, "image/jpeg", 3_750_000L, "image/webp", 3_750_000L, "image/gif", 3_750_000L);
    /** For files Gmail labels only by their name. */
    private static final Map<String, String> BY_EXTENSION = Map.of("pdf", "application/pdf", "png", "image/png", "jpg", "image/jpeg",
        "jpeg", "image/jpeg", "webp", "image/webp", "gif", "image/gif");
    /**
     * A reading with no result after this long is shown as failed, so it can be read again. Longer than the reader's
     * retries (5 deliveries, 5 minutes apart) and a big Fetch's backlog, so a file still on its way is not given up on.
     */
    static final Duration STALE = Duration.ofMinutes(45);
    static final String STALE_DETAIL = "The document was not read in time; try again";
    /** Where case attachments are kept in the documents bucket. */
    public static final String KEY_PREFIX = "cases/";

    private final DocumentPipelinePort pipeline;
    private final GmailPort gmail;
    private final AttachmentReadingRepository readings;
    private final CaseAttachmentRepository attachments;
    private final RequestCaseRepository cases;
    private final CaseMessageRepository messages;
    private final RequestedChanges changes;
    private final AuditTrail audit;
    private final Clock clock;

    public DocumentReadingService(DocumentPipelinePort pipeline, GmailPort gmail, AttachmentReadingRepository readings,
                                  CaseAttachmentRepository attachments, RequestCaseRepository cases, CaseMessageRepository messages,
                                  RequestedChanges changes, AuditTrail audit, Clock clock) {
        this.audit = audit;
        this.pipeline = pipeline;
        this.gmail = gmail;
        this.readings = readings;
        this.attachments = attachments;
        this.cases = cases;
        this.messages = messages;
        this.changes = changes;
        this.clock = clock;
    }

    public boolean isEnabled() {
        return pipeline.isEnabled();
    }

    /**
     * Has one attachment read (or read again). The result arrives later through {@link #apply}.
     *
     * @param accessToken the agent's Gmail token, asked for only when the file has to be copied in from Gmail
     */
    @Transactional
    public AttachmentReading read(CaseAttachment attachment, Supplier<String> accessToken) {
        return read(attachment, CaseService.SYSTEM_ACTOR, accessToken);
    }

    /** As {@link #read(CaseAttachment, Supplier)}, asked for by {@code actorId}: the agent, or the system during intake. */
    @Transactional
    public AttachmentReading read(CaseAttachment attachment, String actorId, Supplier<String> accessToken) {
        AttachmentReading reading = readings.findById(attachment.id()).orElseGet(() -> new AttachmentReading(attachment.id()));
        Instant now = clock.instant();
        String type = type(attachment);
        Long limit = SUPPORTED.get(type);
        if (limit == null || attachment.sizeBytes() > limit) {
            reading.notRead(ReadingStatus.UNSUPPORTED, limit == null ? "Only PDF, PNG, JPEG, WebP and GIF files are read"
                : "Too large to read (over " + limit / 1_000_000 + " MB)", now);
            return readings.save(reading);
        }
        try {
            if (attachment.storedKey() != null && pipeline.exists(attachment.storedKey())) {
                pipeline.readAgain(attachment.storedKey());
            } else {
                // Not stored yet, or deleted after its retention period: copy it in from Gmail. Storing it queues the read.
                String key = KEY_PREFIX + attachment.caseId() + "/" + attachment.id();
                pipeline.store(key, gmail.attachment(accessToken.get(), attachment.gmailMessageId(), attachment.gmailAttachmentId()), type);
                attachment.stored(key);
                attachments.save(attachment);
            }
            reading.reading(now);
            // Only that it was sent for reading; the file and what is read from it stay out of the audit trail.
            audit.caseAction(AuditTrail.DOCUMENT_READ_REQUESTED, attachment.caseId(), actorId, null, null);
        } catch (MailboxException.Revoked | MailboxException.NotConnected e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("attachment could not be sent for reading: {}", e.getClass().getSimpleName());
            reading.notRead(ReadingStatus.FAILED, "The document could not be read right now; try again", now);
        }
        return readings.save(reading);
    }

    /**
     * Stores what the reader read, with the change the client asks for and the checks. Unknown files are ignored, and so
     * is a result that arrives after the case's client was erased, so what was read never comes back.
     */
    @Transactional
    public void apply(ReaderResult result) {
        Optional<CaseAttachment> found = attachmentFor(result.key());
        if (found.isEmpty()) {
            log.warn("document reading for a file that is not a case attachment was ignored");
            return;
        }
        CaseAttachment attachment = found.get();
        RequestCase requestCase = cases.findById(attachment.caseId()).orElseThrow();
        if (requestCase.clientErasedAt() != null) {
            log.info("document reading for case {} was ignored: its client was erased", requestCase.id());
            return;
        }
        AttachmentReading reading = readings.findById(attachment.id()).orElseGet(() -> new AttachmentReading(attachment.id()));
        Instant now = clock.instant();
        if (result.status() != ReadingStatus.READ) {
            reading.notRead(result.status(), result.detail(), now);
            readings.save(reading);
            audit.caseAction(AuditTrail.DOCUMENT_CHECKED, requestCase, CaseService.SYSTEM_ACTOR, null, "NOT_READ_" + result.status().name());
            return;
        }
        String emailText = emailText(requestCase, attachment);
        Extraction extraction = changes.add(result.extraction(), (requestCase.subject() == null ? "" : requestCase.subject()) + "\n" + emailText);
        var requirement = DocumentChecks.requirementFor(extraction.kind(), requestCase.category()).orElse(null);
        var facts = new DocumentChecks.Facts(requestCase.clientName(), TransactionInsights.amountsMentioned(emailText),
            now.atZone(DocumentCheckService.SINGAPORE).toLocalDate());
        List<DocumentChecks.Check> checks = requirement == null ? List.of() : DocumentChecks.check(requirement, extraction, facts);
        reading.read(extraction, requirement, checks, result.model(), now);
        readings.save(reading);
        audit.caseAction(AuditTrail.DOCUMENT_CHECKED, requestCase, CaseService.SYSTEM_ACTOR, null, checkOutcome(requirement, checks));
    }

    /** The checks' result as an audit code: the outcome only, never the evidence or what the document says. */
    static String checkOutcome(RequirementCode requirement, List<DocumentChecks.Check> checks) {
        if (requirement == null) {
            return "NO_CHECKLIST_ITEM";
        }
        if (checks.stream().anyMatch(c -> c.outcome() == DocumentChecks.Outcome.FAIL)) {
            return "CHECKS_FAILED";
        }
        if (checks.stream().anyMatch(c -> c.outcome() == DocumentChecks.Outcome.UNKNOWN)) {
            return "CHECKS_INCOMPLETE";
        }
        return "CHECKS_PASSED";
    }

    /** Readings still waiting after {@link #STALE} are marked failed, so the agent can read them again. */
    @Transactional
    public int expireStale() {
        Instant now = clock.instant();
        return readings.expireWaiting(ReadingStatus.READING, ReadingStatus.FAILED, STALE_DETAIL, now.minus(STALE), now);
    }

    /**
     * The file, from the documents bucket once stored there, otherwise from the agent's Gmail. A file deleted from the
     * bucket after its retention period comes from Gmail again, and is copied in again when next read.
     */
    @Transactional
    public byte[] content(CaseAttachment attachment, Supplier<String> accessToken) {
        if (attachment.storedKey() != null && pipeline.isEnabled()) {
            Optional<byte[]> stored = pipeline.content(attachment.storedKey());
            if (stored.isPresent()) {
                return stored.get();
            }
            attachment.stored(null);
            attachments.save(attachment);
        }
        return gmail.attachment(accessToken.get(), attachment.gmailMessageId(), attachment.gmailAttachmentId());
    }

    /** The client's request, and the email that carried this file when it came in a later reply. */
    String emailText(RequestCase requestCase, CaseAttachment attachment) {
        String details = requestCase.details() == null ? "" : requestCase.details();
        return details + messages.findByCaseIdOrderByOccurredAtAsc(requestCase.id()).stream()
            .filter(m -> attachment.gmailMessageId().equals(m.gmailMessageId()) && !m.bodyText().strip().equals(details.strip()))
            .map(m -> "\n\n" + m.bodyText()).findFirst().orElse("");
    }

    private Optional<CaseAttachment> attachmentFor(String key) {
        if (key == null || !key.startsWith(KEY_PREFIX)) {
            return Optional.empty();
        }
        // cases/<case id>/<attachment id>. Matched by ids, not by the stored key: S3 queues the read as the file lands,
        // which can be before the attachment's stored key is committed.
        String[] parts = key.substring(KEY_PREFIX.length()).split("/");
        try {
            if (parts.length != 2) return Optional.empty();
            UUID caseId = UUID.fromString(parts[0]);
            return attachments.findById(UUID.fromString(parts[1])).filter(attachment -> attachment.caseId().equals(caseId));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    static String type(CaseAttachment attachment) {
        String mime = attachment.mimeType() == null ? "" : attachment.mimeType().toLowerCase(Locale.ROOT).split(";")[0].strip();
        if (mime.equals("image/jpg")) mime = "image/jpeg";
        if (SUPPORTED.containsKey(mime)) return mime;
        String name = attachment.filename() == null ? "" : attachment.filename().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? BY_EXTENSION.getOrDefault(name.substring(dot + 1), mime) : mime;
    }
}

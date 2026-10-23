package com.scrooge.crm.clientrequest.domain.documents;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.mailbox.GmailPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads an attachment with the extraction model and stores what was read. Never throws for a bad or unreadable
 * file: the outcome is stored as the reading's status, so intake and the case page carry on. Mailbox failures
 * that mean the agent must reconnect still propagate.
 */
@Service
public class DocumentReadingService {

    private static final Logger log = LoggerFactory.getLogger(DocumentReadingService.class);
    /** For files Gmail labels only by their name. */
    private static final Map<String, String> BY_EXTENSION = Map.of("pdf", "application/pdf", "png", "image/png", "jpg", "image/jpeg",
        "jpeg", "image/jpeg", "webp", "image/webp", "gif", "image/gif");

    private final DocumentExtractor extractor;
    private final GmailPort gmail;
    private final AttachmentReadingRepository readings;
    private final Clock clock;

    public DocumentReadingService(DocumentExtractor extractor, GmailPort gmail, AttachmentReadingRepository readings, Clock clock) {
        this.extractor = extractor;
        this.gmail = gmail;
        this.readings = readings;
        this.clock = clock;
    }

    public boolean isEnabled() {
        return extractor.isEnabled();
    }

    /**
     * Reads one attachment from the agent's mailbox and stores the result, replacing any earlier one.
     *
     * @param emailText  what the client wrote: their request and the email that carried this file, which together
     *                   say what change they ask for
     * @param clientName the client's name on the case, for the checks recorded with the reading
     */
    @Transactional
    public AttachmentReading read(CaseAttachment attachment, RequestCategory category, String emailSubject, String emailText,
                                  String clientName, String accessToken) {
        AttachmentReading reading = readings.findById(attachment.id()).orElseGet(() -> new AttachmentReading(attachment.id()));
        var now = clock.instant();
        String type = type(attachment);
        Long limit = DocumentExtractor.SUPPORTED.get(type);
        if (limit == null || attachment.sizeBytes() > limit) {
            reading.notRead(ReadingStatus.UNSUPPORTED, limit == null ? "Only PDF, PNG, JPEG, WebP and GIF files are read"
                : "Too large to read (over " + limit / 1_000_000 + " MB)", now);
            return readings.save(reading);
        }
        try {
            byte[] bytes = gmail.attachment(accessToken, attachment.gmailMessageId(), attachment.gmailAttachmentId());
            DocumentExtractor.Outcome outcome = extractor.extract(bytes, type, emailSubject, emailText);
            if (outcome.status() == ReadingStatus.READ) {
                var requirement = DocumentChecks.requirementFor(outcome.extraction().kind(), category).orElse(null);
                var facts = new DocumentChecks.Facts(clientName, com.scrooge.crm.clientrequest.domain.context.TransactionInsights.amountsMentioned(emailText),
                    now.atZone(DocumentCheckService.SINGAPORE).toLocalDate());
                reading.read(outcome.extraction(), requirement,
                    requirement == null ? java.util.List.of() : DocumentChecks.check(requirement, outcome.extraction(), facts), extractor.modelId(), now);
            } else {
                reading.notRead(outcome.status(), outcome.detail(), now);
            }
        } catch (MailboxException.Revoked | MailboxException.NotConnected e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("attachment reading failed: {}", e.getClass().getSimpleName());
            reading.notRead(ReadingStatus.FAILED, "The document could not be read right now; try again", now);
        }
        return readings.save(reading);
    }

    static String type(CaseAttachment attachment) {
        String mime = attachment.mimeType() == null ? "" : attachment.mimeType().toLowerCase(Locale.ROOT).split(";")[0].strip();
        if (mime.equals("image/jpg")) mime = "image/jpeg";
        if (DocumentExtractor.SUPPORTED.containsKey(mime)) return mime;
        String name = attachment.filename() == null ? "" : attachment.filename().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? BY_EXTENSION.getOrDefault(name.substring(dot + 1), mime) : mime;
    }
}

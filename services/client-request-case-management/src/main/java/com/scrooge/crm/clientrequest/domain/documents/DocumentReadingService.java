package com.scrooge.crm.clientrequest.domain.documents;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.mailbox.GmailPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import java.time.Clock;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads an attachment with the configured text reader and records what was found. Never throws for
 * a bad or unreadable file: the outcome is stored as the reading's status, so intake and the case page
 * carry on. Mailbox failures that mean the agent must reconnect still propagate.
 */
@Service
public class DocumentReadingService {

    private static final Logger log = LoggerFactory.getLogger(DocumentReadingService.class);
    private static final Set<String> TYPES = Set.of("image/jpeg", "image/jpg", "image/png", "image/tiff", "application/pdf");
    private static final Set<String> EXTENSIONS = Set.of("jpg", "jpeg", "png", "tif", "tiff", "pdf");

    private final TextReaderPort reader;
    private final GmailPort gmail;
    private final AttachmentReadingRepository readings;
    private final Clock clock;
    private final long maxBytes;
    private final JsonMapper json = JsonMapper.builder().build();

    public DocumentReadingService(TextReaderPort reader, GmailPort gmail, AttachmentReadingRepository readings, Clock clock,
                                  @Value("${crm.client-request.documents.max-bytes:5242880}") long maxBytes) {
        this.reader = reader;
        this.gmail = gmail;
        this.readings = readings;
        this.clock = clock;
        this.maxBytes = maxBytes;
    }

    public boolean isEnabled() {
        return reader.isEnabled();
    }

    /** Reads one attachment from the agent's mailbox and stores the result, replacing any earlier one. */
    @Transactional
    public AttachmentReading read(CaseAttachment attachment, RequestCategory category, String accessToken) {
        AttachmentReading reading = readings.findById(attachment.id()).orElseGet(() -> new AttachmentReading(attachment.id()));
        var now = clock.instant();
        if (!supported(attachment)) {
            reading.notRead(ReadingStatus.UNSUPPORTED, "Only JPG, PNG, TIFF or single-page PDF files up to "
                + (maxBytes / (1024 * 1024)) + " MB are read", now);
            return readings.save(reading);
        }
        try {
            byte[] bytes = gmail.attachment(accessToken, attachment.gmailMessageId(), attachment.gmailAttachmentId());
            if (bytes.length > maxBytes) {
                reading.notRead(ReadingStatus.UNSUPPORTED, "The file is larger than " + (maxBytes / (1024 * 1024)) + " MB", now);
                return readings.save(reading);
            }
            DocumentAnalysis.Result result = DocumentAnalysis.analyse(reader.readText(bytes), category);
            reading.read(result.type(), result.suggested(), json.writeValueAsString(result.fields()), result.excerpt(), now);
        } catch (DocumentUnreadableException e) {
            reading.notRead(ReadingStatus.UNREADABLE, e.getMessage(), now);
        } catch (MailboxException.Revoked | MailboxException.NotConnected e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("attachment reading failed: {}", e.getClass().getSimpleName());
            reading.notRead(ReadingStatus.FAILED, "The document could not be read right now; try again", now);
        }
        return readings.save(reading);
    }

    private boolean supported(CaseAttachment attachment) {
        if (attachment.sizeBytes() > maxBytes) {
            return false;
        }
        String type = attachment.mimeType() == null ? "" : attachment.mimeType().toLowerCase(Locale.ROOT);
        if (TYPES.contains(type)) {
            return true;
        }
        String name = attachment.filename() == null ? "" : attachment.filename().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        return dot >= 0 && EXTENSIONS.contains(name.substring(dot + 1));
    }
}

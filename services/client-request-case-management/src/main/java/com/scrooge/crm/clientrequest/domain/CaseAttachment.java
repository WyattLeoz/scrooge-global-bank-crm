package com.scrooge.crm.clientrequest.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A file the client attached to an email on the case. Only its description is stored; the file stays in Gmail. */
@Entity
@Table(name = "case_attachment")
public class CaseAttachment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "case_id", nullable = false, updatable = false)
    private UUID caseId;

    @Column(name = "gmail_message_id", nullable = false, updatable = false)
    private String gmailMessageId;

    @Column(name = "gmail_attachment_id", nullable = false, updatable = false)
    private String gmailAttachmentId;

    @Column(nullable = false, updatable = false)
    private String filename;

    @Column(name = "mime_type", nullable = false, updatable = false)
    private String mimeType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    /** Where the file is kept in the documents bucket once copied there for reading; null while only in Gmail. */
    @Column(name = "stored_key")
    private String storedKey;

    protected CaseAttachment() {
    }

    public CaseAttachment(UUID caseId, String gmailMessageId, MailMessage.Attachment attachment, Instant receivedAt) {
        this.caseId = caseId;
        this.gmailMessageId = gmailMessageId;
        this.gmailAttachmentId = attachment.attachmentId();
        this.filename = attachment.filename();
        this.mimeType = attachment.mimeType();
        this.sizeBytes = attachment.sizeBytes();
        this.receivedAt = receivedAt;
    }

    public UUID id() {
        return id;
    }

    public UUID caseId() {
        return caseId;
    }

    public String gmailMessageId() {
        return gmailMessageId;
    }

    public String gmailAttachmentId() {
        return gmailAttachmentId;
    }

    public String filename() {
        return filename;
    }

    public String mimeType() {
        return mimeType;
    }

    public long sizeBytes() {
        return sizeBytes;
    }

    public Instant receivedAt() {
        return receivedAt;
    }

    public String storedKey() {
        return storedKey;
    }

    public void stored(String key) {
        this.storedKey = key;
    }
}

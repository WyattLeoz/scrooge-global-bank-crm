package com.scrooge.crm.clientrequest.domain.documents;

import com.scrooge.crm.clientrequest.domain.RequirementCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** The latest reading of one attachment. */
@Entity
@Table(name = "attachment_reading")
public class AttachmentReading {

    @Id
    @Column(name = "attachment_id")
    private UUID attachmentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ReadingStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "document_type")
    private DocumentType documentType;

    @Enumerated(EnumType.STRING)
    @Column(name = "suggested_requirement")
    private RequirementCode suggestedRequirement;

    @Column(name = "fields_json", nullable = false, columnDefinition = "text")
    private String fieldsJson;

    @Column(columnDefinition = "text")
    private String excerpt;

    @Column
    private String detail;

    @Column(name = "read_at", nullable = false)
    private Instant readAt;

    protected AttachmentReading() {
    }

    public AttachmentReading(UUID attachmentId) {
        this.attachmentId = attachmentId;
    }

    public void read(DocumentType type, RequirementCode suggested, String fieldsJson, String excerpt, Instant now) {
        this.status = ReadingStatus.READ;
        this.documentType = type;
        this.suggestedRequirement = suggested;
        this.fieldsJson = fieldsJson;
        this.excerpt = excerpt;
        this.detail = null;
        this.readAt = now;
    }

    public void notRead(ReadingStatus status, String detail, Instant now) {
        this.status = status;
        this.documentType = null;
        this.suggestedRequirement = null;
        this.fieldsJson = "[]";
        this.excerpt = null;
        this.detail = detail;
        this.readAt = now;
    }

    public UUID attachmentId() {
        return attachmentId;
    }

    public ReadingStatus status() {
        return status;
    }

    public DocumentType documentType() {
        return documentType;
    }

    public RequirementCode suggestedRequirement() {
        return suggestedRequirement;
    }

    public String fieldsJson() {
        return fieldsJson;
    }

    public String excerpt() {
        return excerpt;
    }

    public String detail() {
        return detail;
    }

    public Instant readAt() {
        return readAt;
    }
}

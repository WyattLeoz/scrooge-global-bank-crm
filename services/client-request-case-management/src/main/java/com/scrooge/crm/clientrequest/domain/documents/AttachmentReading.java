package com.scrooge.crm.clientrequest.domain.documents;

import com.scrooge.crm.clientrequest.domain.RequirementCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** What was read off one attachment: its kind and the fields the model read. Reading again replaces it. */
@Entity
@Table(name = "attachment_reading")
public class AttachmentReading {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Id
    @Column(name = "attachment_id")
    private UUID attachmentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ReadingStatus status;

    @Enumerated(EnumType.STRING)
    @Column
    private DocumentKind kind;

    /** The coarse type the lake exports. */
    @Enumerated(EnumType.STRING)
    @Column(name = "document_type")
    private DocumentType documentType;

    @Enumerated(EnumType.STRING)
    @Column(name = "suggested_requirement")
    private RequirementCode suggestedRequirement;

    @Column(name = "extraction_json", columnDefinition = "text")
    private String extractionJson;

    @Column
    private String model;

    @Column(name = "check_outcomes", columnDefinition = "text")
    private String checkOutcomes;

    @Column
    private String detail;

    @Column(name = "read_at", nullable = false)
    private Instant readAt;

    protected AttachmentReading() {
    }

    public AttachmentReading(UUID attachmentId) {
        this.attachmentId = attachmentId;
    }

    public void read(Extraction extraction, RequirementCode suggested, java.util.List<DocumentChecks.Check> checks, String model, Instant now) {
        this.status = extraction.kind() == DocumentKind.UNREADABLE ? ReadingStatus.UNREADABLE : ReadingStatus.READ;
        this.kind = extraction.kind();
        this.documentType = DocumentType.of(extraction.kind());
        this.suggestedRequirement = suggested;
        this.extractionJson = JSON.writeValueAsString(extraction);
        var outcomes = new java.util.LinkedHashMap<String, String>();
        checks.forEach(check -> outcomes.put(check.rule(), check.outcome().name()));
        this.checkOutcomes = JSON.writeValueAsString(outcomes);
        this.model = model;
        this.detail = status == ReadingStatus.UNREADABLE ? "Not a document that could be read" : null;
        this.readAt = now;
    }

    /** Sent to the reader; the result replaces this when it comes back. */
    public void reading(Instant now) {
        notRead(ReadingStatus.READING, null, now);
    }

    public void notRead(ReadingStatus status, String detail, Instant now) {
        this.status = status;
        this.kind = null;
        this.documentType = null;
        this.suggestedRequirement = null;
        this.extractionJson = null;
        this.checkOutcomes = null;
        this.model = null;
        this.detail = detail;
        this.readAt = now;
    }

    /** The fields read, when the model read it; empty for files not read and for readings from before. */
    public Optional<Extraction> extraction() {
        return extractionJson == null ? Optional.empty() : Optional.of(JSON.readValue(extractionJson, Extraction.class));
    }

    public UUID attachmentId() {
        return attachmentId;
    }

    public ReadingStatus status() {
        return status;
    }

    public DocumentKind kind() {
        return kind;
    }

    public DocumentType documentType() {
        return documentType;
    }

    public RequirementCode suggestedRequirement() {
        return suggestedRequirement;
    }

    /** {rule: outcome} as worked out when it was read; null when nothing was checked. */
    public String checkOutcomes() {
        return checkOutcomes;
    }

    public String model() {
        return model;
    }

    public String detail() {
        return detail;
    }

    public Instant readAt() {
        return readAt;
    }
}

package com.scrooge.crm.clientmanagement.domain.onboarding;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "client_document")
public class ClientDocument {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "document_type", nullable = false, length = 32)
    private String documentType;

    @Column(name = "filename", nullable = false, length = 255)
    private String filename;

    @Column(name = "mime_type", nullable = false, length = 100)
    private String mimeType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "stored_s3_key", nullable = false, length = 500)
    private String storedS3Key;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ClientDocumentStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extraction_json", columnDefinition = "jsonb")
    private String extractionJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "check_results_json", columnDefinition = "jsonb")
    private String checkResultsJson;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt;

    // The NRIC/FIN the reader found on an identity document: its index hash and last 4, never the number.
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "identity_number_hmac", length = 64)
    private String identityNumberHmac;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "identity_number_last4", length = 4)
    private String identityNumberLast4;

    @Enumerated(EnumType.STRING)
    @Column(name = "identity_number_status", length = 20)
    private IdentityNumberStatus identityNumberStatus;

    protected ClientDocument() {
    }

    public ClientDocument(
        UUID id,
        UUID clientId,
        String documentType,
        String filename,
        String mimeType,
        long sizeBytes,
        String storedS3Key,
        ClientDocumentStatus status,
        Instant uploadedAt
    ) {
        this(id, clientId, documentType, filename, mimeType, sizeBytes, storedS3Key, status, null, null, uploadedAt);
    }

    public ClientDocument(
        UUID id,
        UUID clientId,
        String documentType,
        String filename,
        String mimeType,
        long sizeBytes,
        String storedS3Key,
        String status,
        Instant uploadedAt
    ) {
        this(id, clientId, documentType, filename, mimeType, sizeBytes, storedS3Key, ClientDocumentStatus.fromString(status), null, null, uploadedAt);
    }

    public ClientDocument(
        UUID id,
        UUID clientId,
        String documentType,
        String filename,
        String mimeType,
        long sizeBytes,
        String storedS3Key,
        String status,
        String extractionJson,
        String checkResultsJson,
        Instant uploadedAt
    ) {
        this(id, clientId, documentType, filename, mimeType, sizeBytes, storedS3Key, ClientDocumentStatus.fromString(status), extractionJson, checkResultsJson, uploadedAt);
    }

    public ClientDocument(
        UUID id,
        UUID clientId,
        String documentType,
        String filename,
        String mimeType,
        long sizeBytes,
        String storedS3Key,
        ClientDocumentStatus status,
        String extractionJson,
        String checkResultsJson,
        Instant uploadedAt
    ) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.clientId = Objects.requireNonNull(clientId, "clientId must not be null");
        this.documentType = Objects.requireNonNull(documentType, "documentType must not be null");
        this.filename = Objects.requireNonNull(filename, "filename must not be null");
        this.mimeType = Objects.requireNonNull(mimeType, "mimeType must not be null");
        this.sizeBytes = sizeBytes;
        this.storedS3Key = Objects.requireNonNull(storedS3Key, "storedS3Key must not be null");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.extractionJson = extractionJson;
        this.checkResultsJson = checkResultsJson;
        this.uploadedAt = Objects.requireNonNull(uploadedAt, "uploadedAt must not be null");
    }

    public UUID getId() {
        return id;
    }

    public UUID id() {
        return id;
    }

    public UUID getClientId() {
        return clientId;
    }

    public UUID clientId() {
        return clientId;
    }

    public String getDocumentType() {
        return documentType;
    }

    public String documentType() {
        return documentType;
    }

    public String getFilename() {
        return filename;
    }

    public String filename() {
        return filename;
    }

    public String getMimeType() {
        return mimeType;
    }

    public String mimeType() {
        return mimeType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public long sizeBytes() {
        return sizeBytes;
    }

    public String getStoredS3Key() {
        return storedS3Key;
    }

    public String storedS3Key() {
        return storedS3Key;
    }

    public String getStatus() {
        return status != null ? status.name() : null;
    }

    public String status() {
        return status != null ? status.name() : null;
    }

    public ClientDocumentStatus getStatusEnum() {
        return status;
    }

    public ClientDocumentStatus documentStatus() {
        return status;
    }

    public void setStatus(ClientDocumentStatus status) {
        this.status = Objects.requireNonNull(status, "status must not be null");
    }

    public void setStatus(String status) {
        this.status = ClientDocumentStatus.fromString(status);
    }

    public void updateStatus(ClientDocumentStatus status) {
        setStatus(status);
    }

    public void updateStatus(String status) {
        setStatus(status);
    }

    public void markRejected() {
        this.status = ClientDocumentStatus.REJECTED;
    }

    public String getExtractionJson() {
        return extractionJson;
    }

    public String extractionJson() {
        return extractionJson;
    }

    public void setExtractionJson(String extractionJson) {
        this.extractionJson = extractionJson;
    }

    public void updateExtractionJson(String extractionJson) {
        setExtractionJson(extractionJson);
    }

    public String getCheckResultsJson() {
        return checkResultsJson;
    }

    public String checkResultsJson() {
        return checkResultsJson;
    }

    public void setCheckResultsJson(String checkResultsJson) {
        this.checkResultsJson = checkResultsJson;
    }

    public void updateCheckResultsJson(String checkResultsJson) {
        setCheckResultsJson(checkResultsJson);
    }

    /**
     * Records what the reader found: a READ number arrives already hashed, as its index hash and last 4;
     * the other statuses carry neither.
     */
    public void recordIdentityNumber(IdentityNumberStatus status, String hmac, String last4) {
        if (status == IdentityNumberStatus.READ && (hmac == null || last4 == null)) {
            throw new IllegalArgumentException("a read identity number needs its hash and last 4");
        }
        boolean read = status == IdentityNumberStatus.READ;
        this.identityNumberStatus = status;
        this.identityNumberHmac = read ? hmac : null;
        this.identityNumberLast4 = read ? last4 : null;
    }

    public IdentityNumberStatus identityNumberStatus() {
        return identityNumberStatus;
    }

    public String identityNumberHmac() {
        return identityNumberHmac;
    }

    public String identityNumberLast4() {
        return identityNumberLast4;
    }

    public Instant getUploadedAt() {
        return uploadedAt;
    }

    public Instant uploadedAt() {
        return uploadedAt;
    }
}

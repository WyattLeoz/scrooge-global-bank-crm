package com.scrooge.crm.usermanagement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "email_change_request")
public class EmailChangeRequest {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "initiated_by_user_id", nullable = false, updatable = false)
    private UUID initiatedByUserId;

    @Column(name = "proposed_email", nullable = false, updatable = false, length = 255)
    private String proposedEmail;

    @Column(name = "proposed_email_normalized", nullable = false, updatable = false, length = 255)
    private String proposedEmailNormalized;

    /** One-way hash only; the plaintext verification code is never persisted. */
    @Column(name = "verification_code_hash", nullable = false, length = 255)
    private String verificationCodeHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EmailChangeStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** For JPA only. */
    protected EmailChangeRequest() {
    }

    /** Creates a pending request whose verification secret is stored only as a one-way HMAC. */
    public static EmailChangeRequest pending(
            UUID userId, UUID initiatedByUserId, String proposedEmail, byte[] verificationCodeHash, Instant expiresAt, Instant now) {
        EmailChangeRequest request = new EmailChangeRequest();
        request.id = UUID.randomUUID();
        request.userId = Objects.requireNonNull(userId, "userId");
        request.initiatedByUserId = Objects.requireNonNull(initiatedByUserId, "initiatedByUserId");
        request.proposedEmail = Objects.requireNonNull(proposedEmail, "proposedEmail").trim();
        request.proposedEmailNormalized = CrmUser.normalizeEmail(proposedEmail);
        request.verificationCodeHash = encode(verificationCodeHash);
        request.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        request.status = EmailChangeStatus.PENDING;
        request.createdAt = Objects.requireNonNull(now, "now");
        request.updatedAt = now;
        return request;
    }

    /** Replaces an unredeemed code without creating a second pending request. */
    public void reissue(byte[] verificationCodeHash, Instant expiresAt, Instant now) {
        if (status != EmailChangeStatus.PENDING) {
            throw new IllegalStateException("only a pending request can be reissued");
        }
        this.verificationCodeHash = encode(verificationCodeHash);
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        this.updatedAt = Objects.requireNonNull(now, "now");
    }

    private static String encode(byte[] hash) {
        return Base64.getEncoder().encodeToString(Objects.requireNonNull(hash, "verificationCodeHash"));
    }

    public UUID id() { return id; }
    public UUID userId() { return userId; }
    public UUID initiatedByUserId() { return initiatedByUserId; }
    public String proposedEmail() { return proposedEmail; }
    public String proposedEmailNormalized() { return proposedEmailNormalized; }
    public byte[] verificationCodeHash() { return Base64.getDecoder().decode(verificationCodeHash); }
    public Instant expiresAt() { return expiresAt; }
    public EmailChangeStatus status() { return status; }
    public Instant createdAt() { return createdAt; }
    public Instant updatedAt() { return updatedAt; }
}

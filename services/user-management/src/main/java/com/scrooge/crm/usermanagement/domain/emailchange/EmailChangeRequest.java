package com.scrooge.crm.usermanagement.domain.emailchange;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.notification.NotificationClaimService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationDispatchService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationKey;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutbox;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutboxRepository;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutcome;
import com.scrooge.crm.usermanagement.domain.notification.NotificationPort;
import com.scrooge.crm.usermanagement.domain.notification.NotificationResult;
import com.scrooge.crm.usermanagement.domain.notification.NotificationStatus;
import com.scrooge.crm.usermanagement.domain.notification.NotificationType;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendConflictException;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditDenialReason;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchResult;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditEventNotFoundException;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxClaimService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadService;
import com.scrooge.crm.usermanagement.domain.audit.AuditRedriveService;
import com.scrooge.crm.usermanagement.domain.audit.AuditSettlement;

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

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "previous_email", length = 255)
    private String previousEmail;

    /** Derived request key used only to converge retries of initiation. */
    @Column(name = "initiation_idempotency_key", updatable = false, length = AuditIdempotencyKey.MAX_LENGTH)
    private String initiationIdempotencyKey;

    /** For JPA only. */
    protected EmailChangeRequest() {
    }

    /** Creates a pending request whose verification secret is stored only as a one-way HMAC. */
    public static EmailChangeRequest pending(
            UUID userId, UUID initiatedByUserId, String proposedEmail, byte[] verificationCodeHash, Instant expiresAt, Instant now) {
        return pending(UUID.randomUUID(), userId, initiatedByUserId, proposedEmail, verificationCodeHash, expiresAt, now, null);
    }

    /** Uses the caller-allocated ID so code derivation and persistence share one stable request identity. */
    public static EmailChangeRequest pending(
            UUID id, UUID userId, UUID initiatedByUserId, String proposedEmail, byte[] verificationCodeHash, Instant expiresAt, Instant now) {
        return pending(id, userId, initiatedByUserId, proposedEmail, verificationCodeHash, expiresAt, now, null);
    }

    /** Creates a request with the stable, derived key that identifies an initiation retry. */
    public static EmailChangeRequest pending(
            UUID id, UUID userId, UUID initiatedByUserId, String proposedEmail, byte[] verificationCodeHash, Instant expiresAt,
            Instant now, AuditIdempotencyKey initiationIdempotencyKey) {
        EmailChangeRequest request = new EmailChangeRequest();
        request.id = Objects.requireNonNull(id, "id");
        request.userId = Objects.requireNonNull(userId, "userId");
        request.initiatedByUserId = Objects.requireNonNull(initiatedByUserId, "initiatedByUserId");
        request.proposedEmail = Objects.requireNonNull(proposedEmail, "proposedEmail").trim();
        request.proposedEmailNormalized = CrmUser.normalizeEmail(proposedEmail);
        request.verificationCodeHash = encode(verificationCodeHash);
        request.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        request.status = EmailChangeStatus.PENDING;
        request.createdAt = Objects.requireNonNull(now, "now");
        request.updatedAt = now;
        request.initiationIdempotencyKey = initiationIdempotencyKey == null ? null : initiationIdempotencyKey.value();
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

    public void expire(Instant now) {
        if (status == EmailChangeStatus.PENDING) {
            status = EmailChangeStatus.EXPIRED;
            updatedAt = Objects.requireNonNull(now, "now");
        }
    }

    public void beginApplying(Instant now) {
        if (status != EmailChangeStatus.PENDING) {
            throw new IllegalStateException("only a pending request can begin applying");
        }
        status = EmailChangeStatus.APPLYING;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    public void complete(String previousEmail, Instant now) {
        if (status != EmailChangeStatus.APPLYING) {
            throw new IllegalStateException("only an applying request can complete");
        }
        this.previousEmail = Objects.requireNonNull(previousEmail, "previousEmail").trim();
        status = EmailChangeStatus.COMPLETED;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    public void fail(Instant now) {
        if (status != EmailChangeStatus.PENDING && status != EmailChangeStatus.APPLYING) {
            throw new IllegalStateException("only a pending or applying request can fail");
        }
        status = EmailChangeStatus.FAILED;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    /** Returns the committed number of failed redemption attempts. */
    public int recordFailedAttempt(Instant now) {
        if (status != EmailChangeStatus.PENDING) {
            throw new IllegalStateException("only a pending request can record a failed attempt");
        }
        failedAttempts++;
        updatedAt = Objects.requireNonNull(now, "now");
        return failedAttempts;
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
    public int failedAttempts() { return failedAttempts; }
    public String previousEmail() { return previousEmail; }
    public String initiationIdempotencyKey() { return initiationIdempotencyKey; }
}

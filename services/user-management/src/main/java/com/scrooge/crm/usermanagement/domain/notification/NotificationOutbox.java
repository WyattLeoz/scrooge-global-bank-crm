package com.scrooge.crm.usermanagement.domain.notification;

import com.scrooge.crm.usermanagement.domain.*;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Durable instruction to send a message derived from current request state. */
@Entity
@Table(name = "notification_outbox")
public class NotificationOutbox {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "notification_type", nullable = false, updatable = false, length = 50)
    private NotificationType notificationType;

    @Column(name = "email_change_request_id", nullable = false, updatable = false)
    private UUID emailChangeRequestId;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = NotificationKey.MAX_LENGTH)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private NotificationStatus status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "claimed_by", length = 64)
    private String claimedBy;

    @Column(name = "last_error", length = 100)
    private String lastError;

    @Column(name = "failed_at")
    private Instant failedAt;

    protected NotificationOutbox() {
    }

    public static NotificationOutbox pending(NotificationType type, UUID requestId, NotificationKey key, Instant now) {
        NotificationOutbox notification = new NotificationOutbox();
        notification.id = UUID.randomUUID();
        notification.notificationType = Objects.requireNonNull(type, "type");
        notification.emailChangeRequestId = Objects.requireNonNull(requestId, "requestId");
        notification.idempotencyKey = Objects.requireNonNull(key, "key").value();
        notification.status = NotificationStatus.PENDING;
        notification.nextAttemptAt = Objects.requireNonNull(now, "now");
        notification.createdAt = now;
        return notification;
    }

    public void claim(String claimToken, Instant now) {
        if (status != NotificationStatus.PENDING || claimToken == null || claimToken.isBlank() || claimToken.length() > 64) {
            throw new IllegalStateException("notification cannot be claimed");
        }
        status = NotificationStatus.CLAIMED;
        claimedBy = claimToken;
        claimedAt = Objects.requireNonNull(now, "now");
        attemptCount++;
    }

    public void supersede(String code, Instant now) {
        requireClaimed();
        status = NotificationStatus.SUPERSEDED;
        completedAt = Objects.requireNonNull(now, "now");
        lastError = code;
        claimedAt = null;
        claimedBy = null;
    }

    public void deliver(Instant now) {
        requireClaimed();
        status = NotificationStatus.DELIVERED;
        completedAt = Objects.requireNonNull(now, "now");
        lastError = null;
        claimedAt = null;
        claimedBy = null;
    }

    /** Delivery failures retry indefinitely; an expired request will later supersede the row. */
    public void retryAt(Instant nextAttemptAt, String code) {
        requireClaimed();
        status = NotificationStatus.PENDING;
        this.nextAttemptAt = Objects.requireNonNull(nextAttemptAt, "nextAttemptAt");
        lastError = code;
        claimedAt = null;
        claimedBy = null;
    }

    public void fail(String code, Instant now) {
        requireClaimed();
        status = NotificationStatus.FAILED;
        failedAt = Objects.requireNonNull(now, "now");
        lastError = code;
        claimedAt = null;
        claimedBy = null;
    }

    public UUID id() { return id; }
    public NotificationType notificationType() { return notificationType; }
    public UUID emailChangeRequestId() { return emailChangeRequestId; }
    public String idempotencyKey() { return idempotencyKey; }
    public NotificationStatus status() { return status; }
    public int attemptCount() { return attemptCount; }
    public Instant nextAttemptAt() { return nextAttemptAt; }
    public Instant createdAt() { return createdAt; }
    public Instant completedAt() { return completedAt; }
    public Instant claimedAt() { return claimedAt; }
    public String claimedBy() { return claimedBy; }
    public String lastError() { return lastError; }
    public Instant failedAt() { return failedAt; }

    private void requireClaimed() {
        if (status != NotificationStatus.CLAIMED) {
            throw new IllegalStateException("notification is not claimed");
        }
    }
}

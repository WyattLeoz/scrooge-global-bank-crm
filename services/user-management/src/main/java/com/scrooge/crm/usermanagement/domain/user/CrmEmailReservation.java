package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One durable claim for every address a CRM user has held or is changing to. */
@Entity
@Table(name = "crm_email_reservation")
public class CrmEmailReservation {

    @Id
    @Column(name = "email_normalized", nullable = false, updatable = false, length = 255)
    private String emailNormalized;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "reserved_at", nullable = false, updatable = false)
    private Instant reservedAt;

    /** Null for a retained current/former address; otherwise names the pending request that owns it. */
    @Column(name = "pending_request_id")
    private UUID pendingRequestId;

    /** Whether the current pending claim temporarily occupies an already-retained former address. */
    @Column(name = "retained_before_pending", nullable = false)
    private boolean retainedBeforePending;

    protected CrmEmailReservation() {
    }

    public static CrmEmailReservation pending(String email, UUID userId, UUID requestId, Instant now) {
        CrmEmailReservation reservation = new CrmEmailReservation();
        reservation.emailNormalized = CrmUser.normalizeEmail(Objects.requireNonNull(email, "email"));
        reservation.userId = Objects.requireNonNull(userId, "userId");
        reservation.pendingRequestId = Objects.requireNonNull(requestId, "requestId");
        reservation.reservedAt = Objects.requireNonNull(now, "now");
        return reservation;
    }

    /** A current or former address that remains permanently reserved to its user. */
    public static CrmEmailReservation retained(String email, UUID userId, Instant now) {
        CrmEmailReservation reservation = new CrmEmailReservation();
        reservation.emailNormalized = CrmUser.normalizeEmail(Objects.requireNonNull(email, "email"));
        reservation.userId = Objects.requireNonNull(userId, "userId");
        reservation.reservedAt = Objects.requireNonNull(now, "now");
        return reservation;
    }

    /** Releases only the request that made this a pending claim. Retained claims never release. */
    public boolean releasePending(UUID requestId) {
        if (!Objects.equals(pendingRequestId, requestId)) {
            return false;
        }
        pendingRequestId = null;
        return true;
    }

    /** Temporarily claims one of this user's former retained addresses for a verified switch-back. */
    public void claimRetainedFor(UUID requestId) {
        if (pendingRequestId != null) {
            throw new IllegalStateException("reservation is already pending");
        }
        pendingRequestId = Objects.requireNonNull(requestId, "requestId");
        retainedBeforePending = true;
    }

    public boolean isPendingFor(UUID requestId) { return Objects.equals(pendingRequestId, requestId); }
    public String emailNormalized() { return emailNormalized; }
    public UUID userId() { return userId; }
    public Instant reservedAt() { return reservedAt; }
    public UUID pendingRequestId() { return pendingRequestId; }
    public boolean retainedBeforePending() { return retainedBeforePending; }
}

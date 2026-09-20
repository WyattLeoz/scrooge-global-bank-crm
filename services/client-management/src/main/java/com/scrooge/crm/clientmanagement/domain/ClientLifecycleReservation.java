package com.scrooge.crm.clientmanagement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "client_lifecycle_reservation")
public class ClientLifecycleReservation {

    @Id
    @Column(name = "reservation_id", nullable = false, updatable = false)
    private UUID reservationId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Column(name = "requesting_actor_id", nullable = false, updatable = false, length = 100)
    private String requestingActorId;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 128)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private ReservationStatus status;

    @Column(name = "lease_duration_seconds", nullable = false, updatable = false)
    private int leaseDurationSeconds;

    @Column(name = "release_reason", length = 100)
    private String releaseReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "record_version", nullable = false)
    private long recordVersion;

    protected ClientLifecycleReservation() {
    }

    public ClientLifecycleReservation(
        UUID reservationId,
        UUID clientId,
        String legalEntityId,
        String requestingActorId,
        String idempotencyKey,
        int leaseDurationSeconds,
        Instant now
    ) {
        if (reservationId == null || clientId == null) {
            throw new IllegalArgumentException("reservationId and clientId are required");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legalEntityId is required");
        }
        if (requestingActorId == null || requestingActorId.isBlank()) {
            throw new IllegalArgumentException("requestingActorId is required");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey is required");
        }
        if (leaseDurationSeconds < 5 || leaseDurationSeconds > 60) {
            throw new IllegalArgumentException("leaseDurationSeconds must be between 5 and 60");
        }
        if (now == null) {
            throw new IllegalArgumentException("timestamp is required");
        }

        this.reservationId = reservationId;
        this.clientId = clientId;
        this.legalEntityId = legalEntityId;
        this.requestingActorId = requestingActorId;
        this.idempotencyKey = idempotencyKey;
        this.leaseDurationSeconds = leaseDurationSeconds;
        this.status = ReservationStatus.ACQUIRED;
        this.createdAt = now;
        this.expiresAt = now.plusSeconds(leaseDurationSeconds);
        this.updatedAt = now;
    }

    public UUID reservationId() {
        return reservationId;
    }

    public UUID clientId() {
        return clientId;
    }

    public String legalEntityId() {
        return legalEntityId;
    }

    public String requestingActorId() {
        return requestingActorId;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public ReservationStatus status() {
        return status;
    }

    public int leaseDurationSeconds() {
        return leaseDurationSeconds;
    }

    public String releaseReason() {
        return releaseReason;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant expiresAt() {
        return expiresAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long recordVersion() {
        return recordVersion;
    }

    public boolean isActive(Instant now) {
        return status == ReservationStatus.ACQUIRED && expiresAt.isAfter(now);
    }

    public boolean isExpired(Instant now) {
        return (status == ReservationStatus.ACQUIRED && !expiresAt.isAfter(now)) || status == ReservationStatus.EXPIRED;
    }

    public void commit(Instant now) {
        if (status == ReservationStatus.COMMITTED) {
            return; // Idempotent no-op
        }
        if (status == ReservationStatus.RELEASED) {
            throw new ClientConflictException("Reservation already released");
        }
        if (isExpired(now)) {
            this.status = ReservationStatus.EXPIRED;
            this.updatedAt = now;
            throw new ClientConflictException("Reservation lease has expired");
        }
        this.status = ReservationStatus.COMMITTED;
        this.updatedAt = now;
    }

    public void release(String reason, Instant now) {
        if (status == ReservationStatus.RELEASED) {
            return; // Idempotent no-op
        }
        if (status == ReservationStatus.COMMITTED) {
            throw new ClientConflictException("Cannot release an already committed reservation");
        }
        this.status = ReservationStatus.RELEASED;
        this.releaseReason = reason;
        this.updatedAt = now;
    }
}

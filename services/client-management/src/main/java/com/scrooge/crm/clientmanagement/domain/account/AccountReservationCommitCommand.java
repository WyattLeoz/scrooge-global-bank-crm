package com.scrooge.crm.clientmanagement.domain.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Durable reservation-commit intent written in the same transaction as the account row, ported from
 * Account Management's {@code reservation_commit_outbox}.
 */
@Entity
@Table(name = "account_reservation_commit_outbox")
public class AccountReservationCommitCommand {

    @Id
    @Column(name = "command_id", nullable = false, updatable = false)
    private UUID commandId;

    @Column(name = "reservation_id", nullable = false, updatable = false)
    private UUID reservationId;

    @Column(name = "correlation_id", nullable = false, updatable = false, length = 128)
    private String correlationId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    protected AccountReservationCommitCommand() {
    }

    public AccountReservationCommitCommand(UUID commandId, UUID reservationId, String correlationId, Instant createdAt) {
        if (commandId == null || reservationId == null || createdAt == null) {
            throw new IllegalArgumentException("reservation commit fields are required");
        }
        if (correlationId == null || correlationId.isBlank()) {
            throw new IllegalArgumentException("correlation ID is required");
        }
        this.commandId = commandId;
        this.reservationId = reservationId;
        this.correlationId = correlationId;
        this.createdAt = createdAt;
    }

    /**
     * Rebuilds a persisted reservation-commit command verbatim, including its completion state and
     * attempt count. Used only by the one-shot account migrator.
     */
    public static AccountReservationCommitCommand reconstruct(
        UUID commandId, UUID reservationId, String correlationId, Instant createdAt, Instant completedAt, int attempts
    ) {
        AccountReservationCommitCommand command = new AccountReservationCommitCommand(commandId, reservationId,
            correlationId, createdAt);
        command.completedAt = completedAt;
        command.attempts = attempts;
        return command;
    }

    public void attempted() {
        attempts++;
    }

    public void completed(Instant at) {
        completedAt = at;
    }

    public boolean isPending() {
        return completedAt == null;
    }

    public UUID commandId() {
        return commandId;
    }

    public UUID reservationId() {
        return reservationId;
    }

    public String correlationId() {
        return correlationId;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant completedAt() {
        return completedAt;
    }

    public int attempts() {
        return attempts;
    }
}

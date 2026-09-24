package com.scrooge.crm.accountmanagement.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "reservation_commit_outbox")
public class ReservationCommitCommand {
	@Id
	private UUID commandId;
	private UUID reservationId;
	private String correlationId;
	private Instant createdAt;
	private Instant completedAt;
	private int attempts;

	protected ReservationCommitCommand() {
	}

	public ReservationCommitCommand(UUID commandId, UUID reservationId, String correlationId, Instant createdAt) {
		this.commandId = commandId;
		this.reservationId = reservationId;
		this.correlationId = correlationId;
		this.createdAt = createdAt;
	}

	public void attempted() {
		attempts++;
	}

	public void completed(Instant at) {
		completedAt = at;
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

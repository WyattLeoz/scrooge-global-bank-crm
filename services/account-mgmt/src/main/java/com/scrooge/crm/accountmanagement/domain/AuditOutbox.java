package com.scrooge.crm.accountmanagement.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "audit_outbox")
public class AuditOutbox {
	@Id
	private UUID eventId;
	private String operationId;
	private String correlationId;
	private String actorSubject;
	private UUID clientId;
	private UUID accountId;
	private String action;
	private String outcome;
	private Instant occurredAt;
	private Instant deliveredAt;
	private int attempts;

	protected AuditOutbox() {
	}

	public AuditOutbox(UUID eventId, String operationId, String correlationId, String actorSubject, UUID clientId,
			UUID accountId, String action, String outcome, Instant occurredAt) {
		this.eventId = eventId;
		this.operationId = operationId;
		this.correlationId = correlationId;
		this.actorSubject = actorSubject;
		this.clientId = clientId;
		this.accountId = accountId;
		this.action = action;
		this.outcome = outcome;
		this.occurredAt = occurredAt;
	}

	public void delivered(Instant at) {
		deliveredAt = at;
	}

	public void attempted() {
		attempts++;
	}

	public UUID eventId() {
		return eventId;
	}

	public String operationId() {
		return operationId;
	}

	public String correlationId() {
		return correlationId;
	}

	public String actorSubject() {
		return actorSubject;
	}

	public UUID clientId() {
		return clientId;
	}

	public UUID accountId() {
		return accountId;
	}

	public String action() {
		return action;
	}

	public String outcome() {
		return outcome;
	}

	public Instant occurredAt() {
		return occurredAt;
	}

	public Instant deliveredAt() {
		return deliveredAt;
	}

	public int attempts() {
		return attempts;
	}
}

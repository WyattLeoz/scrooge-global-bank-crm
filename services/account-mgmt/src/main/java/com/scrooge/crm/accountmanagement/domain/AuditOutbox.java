package com.scrooge.crm.accountmanagement.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
	private String actorId;
	private UUID clientId;
	private UUID accountId;
	private String action;
	private String outcome;
	private Instant occurredAt;
	private Instant deliveredAt;
	private int attempts;
	@Enumerated(EnumType.STRING)
	private AuditDeliveryStatus deliveryStatus;
	private Instant nextAttemptAt;
	private String lastErrorCategory;
	private Instant failedAt;
	private int redriveCount;

	protected AuditOutbox() {
	}

	public AuditOutbox(UUID eventId, String operationId, String correlationId, String actorId, UUID clientId,
			UUID accountId, String action, String outcome, Instant occurredAt) {
		this.eventId = eventId;
		this.operationId = operationId;
		this.correlationId = correlationId;
		this.actorId = actorId;
		this.clientId = clientId;
		this.accountId = accountId;
		this.action = action;
		this.outcome = outcome;
		this.occurredAt = occurredAt;
		this.deliveryStatus = AuditDeliveryStatus.PENDING;
		this.nextAttemptAt = occurredAt;
	}

	public void delivered(Instant at) {
		requirePending();
		deliveredAt = at;
		deliveryStatus = AuditDeliveryStatus.DELIVERED;
		lastErrorCategory = null;
		failedAt = null;
	}

	public void attempted() {
		requirePending();
		attempts++;
	}

	public void retryAt(Instant at, String errorCategory) {
		requirePending();
		deliveryStatus = AuditDeliveryStatus.PENDING;
		nextAttemptAt = at;
		lastErrorCategory = errorCategory;
	}

	public void failed(Instant at, String errorCategory) {
		requirePending();
		deliveryStatus = AuditDeliveryStatus.FAILED;
		failedAt = at;
		lastErrorCategory = errorCategory;
	}

	public void redrive(Instant at) {
		if (deliveryStatus != AuditDeliveryStatus.FAILED)
			throw new IllegalStateException("only failed audit events can be redriven");
		deliveryStatus = AuditDeliveryStatus.PENDING;
		nextAttemptAt = at;
		failedAt = null;
		lastErrorCategory = null;
		attempts = 0;
		redriveCount++;
	}

	private void requirePending() {
		if (deliveryStatus != AuditDeliveryStatus.PENDING)
			throw new IllegalStateException("audit event is not pending delivery");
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

	public String actorId() {
		return actorId;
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

	public AuditDeliveryStatus deliveryStatus() {
		return deliveryStatus;
	}

	public Instant nextAttemptAt() {
		return nextAttemptAt;
	}

	public String lastErrorCategory() {
		return lastErrorCategory;
	}

	public Instant failedAt() {
		return failedAt;
	}

	public int redriveCount() {
		return redriveCount;
	}
}

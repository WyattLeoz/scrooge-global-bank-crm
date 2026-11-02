package com.scrooge.crm.clientrequest.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Metadata-only audit event written in the same transaction as its case timeline event, or, for an
 * email an agent sends a client outside any case, on its own with no case.
 */
@Entity
@Table(name = "audit_outbox")
public class AuditOutbox {

    @Id
    @Column(name = "event_id", updatable = false)
    private UUID eventId;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    @Column(name = "case_id", updatable = false)
    private UUID caseId;

    @Column(name = "client_id", updatable = false)
    private String clientId;

    @Column(nullable = false, updatable = false)
    private String action;

    @Column(name = "actor_id", nullable = false, updatable = false)
    private String actorId;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    /** Where the action came from when the actor alone does not say: AI_PROPOSED, AI_MODEL or STANDARD_REPLY. */
    @Column(updatable = false, length = 40)
    private String origin;

    /** A short outcome code, such as a document check's result. Never content. */
    @Column(name = "reason_code", updatable = false, length = 80)
    private String reasonCode;

    @Column(nullable = false)
    private String status = "PENDING";

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "available_at", nullable = false)
    private Instant availableAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    @Column(name = "last_error", length = 120)
    private String lastError;

    protected AuditOutbox() {
    }

    public AuditOutbox(CaseEvent event, String clientId) {
        this.eventId = event.id();
        this.idempotencyKey = "case-event:" + event.id();
        this.caseId = event.caseId();
        this.clientId = clientId;
        this.action = "CASE_" + event.eventType().name();
        this.actorId = event.actorId();
        this.occurredAt = event.occurredAt();
        this.availableAt = event.occurredAt();
    }

    /**
     * A case timeline event audited under a more specific action than {@code CASE_<event type>}, such as
     * {@code CASE_DUE_DATE_CHANGED} for an {@link CaseEventType#EDITED} entry, or with its origin.
     */
    public AuditOutbox(CaseEvent event, String clientId, String action, String origin) {
        this(event, clientId);
        this.action = action;
        this.origin = origin;
    }

    /**
     * An audited action with no timeline entry: on a case, for a client, or for neither (an agent's own rules or
     * connections). Only identifiers and codes are recorded, never text from an email, a document or a prompt.
     */
    public static AuditOutbox action(String action, UUID caseId, String clientId, String actorId, Instant occurredAt,
                                     String origin, String reasonCode) {
        AuditOutbox event = new AuditOutbox();
        event.eventId = UUID.randomUUID();
        event.idempotencyKey = "case-action:" + event.eventId;
        event.caseId = caseId;
        event.clientId = clientId;
        event.action = action;
        event.actorId = actorId;
        event.occurredAt = occurredAt;
        event.availableAt = occurredAt;
        event.origin = origin;
        event.reasonCode = reasonCode;
        return event;
    }

    /** An agent emailed one of their clients from outside a case. Never records the subject or body. */
    public static AuditOutbox clientEmailSent(String clientId, String actorId, Instant occurredAt) {
        AuditOutbox event = new AuditOutbox();
        event.eventId = UUID.randomUUID();
        event.idempotencyKey = "client-email:" + event.eventId;
        event.clientId = clientId;
        event.action = "CASE_CLIENT_EMAIL_SENT";
        event.actorId = actorId;
        event.occurredAt = occurredAt;
        event.availableAt = occurredAt;
        return event;
    }

    /** An agent had a conversation with one of their clients read for client memory. Never records any of the text. */
    public static AuditOutbox clientMemoryRead(String clientId, String actorId, Instant occurredAt) {
        AuditOutbox event = new AuditOutbox();
        event.eventId = UUID.randomUUID();
        event.idempotencyKey = "client-memory:" + event.eventId;
        event.clientId = clientId;
        event.action = "CASE_CLIENT_MEMORY_READ";
        event.actorId = actorId;
        event.occurredAt = occurredAt;
        event.availableAt = occurredAt;
        return event;
    }

    /**
     * An agent confirmed one of their clients agreed to the AI notetaker, and sent it to their meeting. The actor is who
     * confirmed and {@code occurredAt} when; nothing about the meeting or anything said is recorded.
     */
    public static AuditOutbox clientMemoryNotetakerSent(String clientId, String actorId, Instant occurredAt) {
        return clientMemoryNotetaker("CASE_CLIENT_MEMORY_NOTETAKER_SENT", clientId, actorId, occurredAt);
    }

    /** An agent took the AI notetaker out of a meeting with one of their clients; its transcript is not offered. */
    public static AuditOutbox clientMemoryNotetakerStopped(String clientId, String actorId, Instant occurredAt) {
        return clientMemoryNotetaker("CASE_CLIENT_MEMORY_NOTETAKER_STOPPED", clientId, actorId, occurredAt);
    }

    private static AuditOutbox clientMemoryNotetaker(String action, String clientId, String actorId, Instant occurredAt) {
        AuditOutbox event = new AuditOutbox();
        event.eventId = UUID.randomUUID();
        event.idempotencyKey = "client-memory-notetaker:" + event.eventId;
        event.clientId = clientId;
        event.action = action;
        event.actorId = actorId;
        event.occurredAt = occurredAt;
        event.availableAt = occurredAt;
        return event;
    }

    public UUID eventId() {
        return eventId;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public UUID caseId() {
        return caseId;
    }

    public String clientId() {
        return clientId;
    }

    public String action() {
        return action;
    }

    public String actorId() {
        return actorId;
    }

    public Instant occurredAt() {
        return occurredAt;
    }

    public String origin() {
        return origin;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public void delivered(Instant now) {
        status = "DELIVERED";
        deliveredAt = now;
        lastError = null;
    }

    public void retry(Instant now, String error) {
        attemptCount++;
        long backoffSeconds = Math.min(900, 30L << Math.min(attemptCount - 1, 5));
        availableAt = now.plusSeconds(backoffSeconds);
        lastError = error == null ? "DELIVERY_FAILED" : error.substring(0, Math.min(120, error.length()));
    }
}

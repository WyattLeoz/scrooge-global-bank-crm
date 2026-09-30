package com.scrooge.crm.meetingcopilot.domain.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One recorded workflow event (invariant 5): generation, regeneration,
 * review, approval, export or a processing failure.
 *
 * <p>A plain, synchronously-written, append-only row - not an outbox with a
 * dispatcher. Nothing in the confirmed MVP scope forwards these events to an
 * external store, unlike user-management's audit_outbox, which exists to
 * reliably reach DynamoDB across a process boundary. The service that
 * actually calls this at every action point is added in Phase 8 alongside
 * the forced-failure tests - this phase only establishes that an event row
 * exists and round-trips.
 */
@Entity
@Table(name = "copilot_event")
public class CopilotEvent {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "actor_id", updatable = false)
    private UUID actorId;

    @Column(name = "meeting_id", nullable = false, updatable = false)
    private UUID meetingId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "action", nullable = false, length = 40, updatable = false)
    private String action;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 20, updatable = false)
    private CopilotEventOutcome outcome;

    @Column(name = "detail", updatable = false)
    private String detail;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "correlation_id", nullable = false, length = 128, updatable = false)
    private String correlationId;

    /** For JPA only. */
    protected CopilotEvent() {
    }

    private CopilotEvent(
            UUID id, UUID actorId, UUID meetingId, UUID clientId, String action,
            CopilotEventOutcome outcome, String detail, Instant occurredAt, String correlationId) {
        this.id = Objects.requireNonNull(id, "id");
        this.actorId = actorId;
        this.meetingId = Objects.requireNonNull(meetingId, "meetingId");
        this.clientId = Objects.requireNonNull(clientId, "clientId");
        this.action = Objects.requireNonNull(action, "action");
        this.outcome = Objects.requireNonNull(outcome, "outcome");
        this.detail = detail;
        this.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt");
        this.correlationId = Objects.requireNonNull(correlationId, "correlationId");
    }

    /**
     * Records one workflow event.
     *
     * @param actorId nullable - a system-initiated event (e.g. a scheduled
     *                retry) may have no acting Agent
     */
    public static CopilotEvent record(
            UUID id, UUID actorId, UUID meetingId, UUID clientId, String action,
            CopilotEventOutcome outcome, String detail, Instant occurredAt, String correlationId) {
        return new CopilotEvent(id, actorId, meetingId, clientId, action, outcome, detail, occurredAt, correlationId);
    }

    public UUID id() {
        return id;
    }

    public UUID actorId() {
        return actorId;
    }

    public UUID meetingId() {
        return meetingId;
    }

    public UUID clientId() {
        return clientId;
    }

    public String action() {
        return action;
    }

    public CopilotEventOutcome outcome() {
        return outcome;
    }

    public String detail() {
        return detail;
    }

    public Instant occurredAt() {
        return occurredAt;
    }

    public String correlationId() {
        return correlationId;
    }
}

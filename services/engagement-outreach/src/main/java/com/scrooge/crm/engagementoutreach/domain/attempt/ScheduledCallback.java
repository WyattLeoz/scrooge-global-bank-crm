package com.scrooge.crm.engagementoutreach.domain.attempt;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A callback the client asked for, booked to the Agent who logged the request. A client has at
 * most one OPEN callback at a time (uq_callback_one_open).
 */
@Entity
@Table(name = "scheduled_callback")
public class ScheduledCallback {

    @Id
    private UUID callbackId;

    private UUID clientId;

    /** Null only on rows the previous release wrote; read as the configured legal entity. */
    private String legalEntityId;

    private String agentId;

    private Instant dueAt;

    /** The CALLBACK_REQUESTED attempt that created this callback. */
    private UUID sourceAttemptId;

    @Enumerated(EnumType.STRING)
    private CallbackStatus status;

    private UUID resolvedByAttemptId;

    private Instant resolvedAt;

    protected ScheduledCallback() {
    }

    public ScheduledCallback(UUID callbackId, UUID clientId, String legalEntityId, String agentId, Instant dueAt,
            UUID sourceAttemptId) {
        this.callbackId = callbackId;
        this.clientId = clientId;
        this.legalEntityId = legalEntityId;
        this.agentId = agentId;
        this.dueAt = dueAt;
        this.sourceAttemptId = sourceAttemptId;
        this.status = CallbackStatus.OPEN;
    }

    /** A callback with its resolution already known, as in seeded history. */
    public ScheduledCallback(UUID callbackId, UUID clientId, String legalEntityId, String agentId, Instant dueAt,
            UUID sourceAttemptId, CallbackStatus status, UUID resolvedByAttemptId, Instant resolvedAt) {
        this(callbackId, clientId, legalEntityId, agentId, dueAt, sourceAttemptId);
        this.status = status;
        this.resolvedByAttemptId = resolvedByAttemptId;
        this.resolvedAt = resolvedAt;
    }

    /** Replaced by a newer callback request. */
    public void cancel(Instant now) {
        if (status == CallbackStatus.OPEN) {
            status = CallbackStatus.CANCELLED;
            resolvedAt = now;
        }
    }

    /** A later contact with the client happened, so the callback is done. */
    public void complete(UUID byAttemptId, Instant now) {
        if (status == CallbackStatus.OPEN) {
            status = CallbackStatus.DONE;
            resolvedByAttemptId = byAttemptId;
            resolvedAt = now;
        }
    }

    public UUID getCallbackId() {
        return callbackId;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getLegalEntityId() {
        return legalEntityId;
    }

    public String getAgentId() {
        return agentId;
    }

    public Instant getDueAt() {
        return dueAt;
    }

    public UUID getSourceAttemptId() {
        return sourceAttemptId;
    }

    public CallbackStatus getStatus() {
        return status;
    }

    public UUID getResolvedByAttemptId() {
        return resolvedByAttemptId;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }
}

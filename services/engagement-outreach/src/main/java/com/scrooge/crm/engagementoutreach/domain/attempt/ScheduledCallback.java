package com.scrooge.crm.engagementoutreach.domain.attempt;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A callback the client asked for. A client has at most one OPEN callback at a time. */
@Entity
@Table(name = "scheduled_callback")
public class ScheduledCallback {

    @Id
    private UUID callbackId;

    private UUID clientId;

    private String agentId;

    private UUID campaignId;

    private Instant dueAt;

    /** The CALLBACK_REQUESTED attempt that created this callback. */
    private UUID sourceAttemptId;

    @Enumerated(EnumType.STRING)
    private CallbackStatus status;

    private UUID resolvedByAttemptId;

    private Instant resolvedAt;

    protected ScheduledCallback() {
    }

    public ScheduledCallback(UUID callbackId, UUID clientId, String agentId, UUID campaignId, Instant dueAt,
            UUID sourceAttemptId, CallbackStatus status) {
        this.callbackId = callbackId;
        this.clientId = clientId;
        this.agentId = agentId;
        this.campaignId = campaignId;
        this.dueAt = dueAt;
        this.sourceAttemptId = sourceAttemptId;
        this.status = status;
    }

    /** A callback with its resolution already known, as in seeded history. */
    public ScheduledCallback(UUID callbackId, UUID clientId, String agentId, UUID campaignId, Instant dueAt,
            UUID sourceAttemptId, CallbackStatus status, UUID resolvedByAttemptId, Instant resolvedAt) {
        this(callbackId, clientId, agentId, campaignId, dueAt, sourceAttemptId, status);
        this.resolvedByAttemptId = resolvedByAttemptId;
        this.resolvedAt = resolvedAt;
    }

    /** Replaced by a newer callback request, or cancelled by the agent. */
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

    public String getAgentId() {
        return agentId;
    }

    public UUID getCampaignId() {
        return campaignId;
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

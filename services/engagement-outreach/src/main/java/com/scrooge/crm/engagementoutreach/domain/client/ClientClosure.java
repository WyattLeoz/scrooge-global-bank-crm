package com.scrooge.crm.engagementoutreach.domain.client;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A closure stops all outbound outreach to a client. The database allows at most one open
 * closure per client (uq_closure_open). Closures are no longer reopened through this service;
 * reopened rows from earlier releases stay as history.
 */
@Entity
@Table(name = "client_closure")
public class ClientClosure {

    @Id
    private UUID closureId;

    private UUID clientId;

    /** Null only on rows the previous release wrote; read as the configured legal entity. */
    private String legalEntityId;

    @Enumerated(EnumType.STRING)
    private ClosureReason reason;

    private String closedBy;

    private Instant closedAt;

    private UUID sourceAttemptId;

    private Instant reopenedAt;

    protected ClientClosure() {
    }

    public ClientClosure(UUID closureId, UUID clientId, String legalEntityId, ClosureReason reason, String closedBy,
            Instant closedAt, UUID sourceAttemptId) {
        this.closureId = closureId;
        this.clientId = clientId;
        this.legalEntityId = legalEntityId;
        this.reason = reason;
        this.closedBy = closedBy;
        this.closedAt = closedAt;
        this.sourceAttemptId = sourceAttemptId;
    }

    public UUID getClosureId() {
        return closureId;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getLegalEntityId() {
        return legalEntityId;
    }

    public ClosureReason getReason() {
        return reason;
    }

    public String getClosedBy() {
        return closedBy;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public UUID getSourceAttemptId() {
        return sourceAttemptId;
    }

    public Instant getReopenedAt() {
        return reopenedAt;
    }
}

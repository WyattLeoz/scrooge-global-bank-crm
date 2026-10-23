package com.scrooge.crm.engagementoutreach.domain.client;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A closure stops all outreach to a client. Reopening fills the three reopen columns together;
 * the database allows at most one open closure per client.
 */
@Entity
@Table(name = "client_closure")
public class ClientClosure {

    @Id
    private UUID closureId;

    private UUID clientId;

    @Enumerated(EnumType.STRING)
    private ClosureReason reason;

    private String closedBy;

    private Instant closedAt;

    private UUID sourceAttemptId;

    private String reopenedBy;

    private Instant reopenedAt;

    private String reopenReason;

    protected ClientClosure() {
    }

    public ClientClosure(UUID closureId, UUID clientId, ClosureReason reason, String closedBy, Instant closedAt,
            UUID sourceAttemptId) {
        this.closureId = closureId;
        this.clientId = clientId;
        this.reason = reason;
        this.closedBy = closedBy;
        this.closedAt = closedAt;
        this.sourceAttemptId = sourceAttemptId;
    }

    public boolean isOpen() {
        return reopenedAt == null;
    }

    /** Lifts the closure; the client's engagement is then re-derived from their history. */
    public void reopen(String by, Instant at, String reason) {
        if (!isOpen()) {
            throw new IllegalStateException("Closure " + closureId + " is already reopened");
        }
        this.reopenedBy = by;
        this.reopenedAt = at;
        this.reopenReason = reason;
    }

    public UUID getClosureId() {
        return closureId;
    }

    public UUID getClientId() {
        return clientId;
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

    public String getReopenedBy() {
        return reopenedBy;
    }

    public Instant getReopenedAt() {
        return reopenedAt;
    }

    public String getReopenReason() {
        return reopenReason;
    }
}

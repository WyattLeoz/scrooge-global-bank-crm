package com.scrooge.crm.clientmanagement.domain.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Account-scoped audit intent. Ported from Account Management's {@code audit_outbox}: the same
 * record doubles as the account-creation idempotency ledger keyed by
 * {@code (operation_id, action, actor_id)}.
 */
@Entity
@Table(name = "account_audit_outbox")
public class AccountAuditOutbox extends AuditDeliveryOutbox {

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    // Null for collection reads that must not invent an account identifier.
    @Column(name = "account_id", updatable = false)
    private UUID accountId;

    @Column(name = "action", nullable = false, updatable = false, length = 40)
    private String action;

    @Column(name = "outcome", nullable = false, updatable = false, length = 20)
    private String outcome;

    protected AccountAuditOutbox() {
    }

    public AccountAuditOutbox(
        UUID eventId,
        String operationId,
        String correlationId,
        String actorId,
        UUID clientId,
        UUID accountId,
        String action,
        String outcome,
        Instant occurredAt
    ) {
        if (eventId == null || clientId == null || occurredAt == null) {
            throw new IllegalArgumentException("account audit event fields are required");
        }
        super(eventId, operationId, correlationId, actorId, occurredAt);
        requireText(action, "action");
        requireText(outcome, "outcome");
        this.clientId = clientId;
        this.accountId = accountId;
        this.action = action;
        this.outcome = outcome;
    }

    @Override
    protected String auditName() {
        return "account audit";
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
}

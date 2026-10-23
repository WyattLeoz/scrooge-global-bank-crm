package com.scrooge.crm.clientmanagement.domain.audit;

import com.scrooge.crm.clientmanagement.domain.transaction.TransactionReadAction;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Durable local audit intent for a transaction read. Stores only actor, action, outcome,
 * identifiers, correlation ID, legal-entity deployment identity, reason category, and occurrence
 * instant. Amounts, descriptions, secrets, and raw source payloads never enter this record.
 *
 * <p>
 * The record is committed before the protected operation returns. An independent dispatcher
 * delivers it to the User Management-owned shared audit store with the same retry, redrive, and
 * terminal-failure behaviour as account audit intent.
 */
@Entity
@Table(name = "transaction_read_audit_outbox")
public class TransactionReadAuditOutbox extends AuditDeliveryOutbox {

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    // Null for client-scoped collection reads that must not invent an account identifier.
    @Column(name = "account_id", updatable = false)
    private UUID accountId;

    // Null for collection reads that must not invent a transaction identifier.
    @Column(name = "transaction_id", updatable = false)
    private UUID transactionId;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 40)
    private TransactionReadAction action;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, updatable = false, length = 20)
    private TransactionReadAuditOutcome outcome;

    @Column(name = "reason_category", length = 40)
    private String reasonCategory;

    protected TransactionReadAuditOutbox() {
    }

    public TransactionReadAuditOutbox(
        UUID eventId,
        String operationId,
        String correlationId,
        String actorId,
        UUID clientId,
        UUID accountId,
        UUID transactionId,
        String legalEntityId,
        TransactionReadAction action,
        TransactionReadAuditOutcome outcome,
        String reasonCategory,
        Instant occurredAt
    ) {
        if (eventId == null || legalEntityId == null || action == null
            || outcome == null || occurredAt == null) {
            throw new IllegalArgumentException("transaction read audit event fields are required");
        }
        // An authorization-dependency failure or unresolved-detail denial may arrive before the
        // owning client is resolved; at least one resource identifier is always required.
        if (clientId == null && accountId == null && transactionId == null) {
            throw new IllegalArgumentException("transaction read audit event requires a resource identifier");
        }
        super(eventId, operationId, correlationId, actorId, occurredAt);
        requireText(legalEntityId, "legal entity ID");
        this.clientId = clientId;
        this.accountId = accountId;
        this.transactionId = transactionId;
        this.legalEntityId = legalEntityId;
        this.action = action;
        this.outcome = outcome;
        this.reasonCategory = reasonCategory;
    }

    @Override
    protected String auditName() {
        return "transaction read audit";
    }

    public UUID clientId() {
        return clientId;
    }

    public UUID accountId() {
        return accountId;
    }

    public UUID transactionId() {
        return transactionId;
    }

    public String legalEntityId() {
        return legalEntityId;
    }

    public TransactionReadAction action() {
        return action;
    }

    public TransactionReadAuditOutcome outcome() {
        return outcome;
    }

    public String reasonCategory() {
        return reasonCategory;
    }
}

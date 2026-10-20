package com.scrooge.crm.clientmanagement.domain.transaction;

import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutcome;
import java.util.UUID;

/**
 * The sanitized evidence of a transaction read attempt: actor, action, outcome, relevant
 * identifiers, correlation ID, and a reason category. The occurrence instant and the legal-entity
 * deployment identity are added from trusted context when the intent is recorded. Amounts,
 * descriptions, secrets, and raw source payloads are never part of a read intent.
 */
public record TransactionReadIntent(
    String actorReference,
    TransactionReadAction action,
    TransactionReadAuditOutcome outcome,
    String reasonCategory,
    UUID clientId,
    UUID accountId,
    UUID transactionId,
    String correlationId
) {

    public TransactionReadIntent {
        if (actorReference == null || actorReference.isBlank()) {
            throw new IllegalArgumentException("actor reference is required");
        }
        if (action == null || outcome == null) {
            throw new IllegalArgumentException("action and outcome are required");
        }
        if (correlationId == null || correlationId.isBlank()) {
            throw new IllegalArgumentException("correlation ID is required");
        }
    }
}

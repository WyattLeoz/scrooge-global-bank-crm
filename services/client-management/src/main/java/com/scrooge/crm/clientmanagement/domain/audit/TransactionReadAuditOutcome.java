package com.scrooge.crm.clientmanagement.domain.audit;

/**
 * Outcome of an audited transaction read. {@code SUCCEEDED} reads are recorded durably before the
 * response is returned; {@code DENIED} and {@code FAILED} reads are recorded independently so the
 * evidence survives the rejected request.
 */
public enum TransactionReadAuditOutcome {
    SUCCEEDED,
    DENIED,
    FAILED
}

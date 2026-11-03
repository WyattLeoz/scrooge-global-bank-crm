package com.scrooge.crm.clientmanagement.domain.audit;

/**
 * Audit outcome of an import lifecycle event. {@code SUCCEEDED}, {@code PARTIALLY_SUCCESSFUL} and
 * {@code SKIPPED} map onto the corresponding import run status; {@code FAILED} covers a failed run.
 * {@code DENIED} is allowed by the outbox's check constraint but not written by the import.
 */
public enum ImportAuditOutcome {
    SUCCEEDED,
    PARTIALLY_SUCCESSFUL,
    FAILED,
    DENIED,
    SKIPPED
}

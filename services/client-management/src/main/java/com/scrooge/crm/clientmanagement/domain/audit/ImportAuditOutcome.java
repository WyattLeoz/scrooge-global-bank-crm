package com.scrooge.crm.clientmanagement.domain.audit;

/**
 * Audit outcome of an import lifecycle event. {@code SUCCEEDED}, {@code PARTIALLY_SUCCESSFUL} and
 * {@code SKIPPED} map onto the corresponding import run status; {@code FAILED} covers a failed run or
 * a rejected cursor maintenance attempt.
 */
public enum ImportAuditOutcome {
    SUCCEEDED,
    PARTIALLY_SUCCESSFUL,
    FAILED,
    DENIED,
    SKIPPED
}

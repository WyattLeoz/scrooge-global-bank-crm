package com.scrooge.crm.clientmanagement.domain.audit;

/**
 * Stable audit actions for core-banking import lifecycle and cursor maintenance. These are the only
 * two import audit actions; both are accepted from the {@code CLIENT_MANAGEMENT} audit source.
 */
public enum ImportAuditAction {
    TRANSACTION_IMPORT_STARTED,
    TRANSACTION_IMPORT_COMPLETED,
    TRANSACTION_IMPORT_RUN,
    TRANSACTION_IMPORT_CURSOR_RESET
}

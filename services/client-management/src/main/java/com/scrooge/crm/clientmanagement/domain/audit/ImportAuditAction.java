package com.scrooge.crm.clientmanagement.domain.audit;

/**
 * Stable audit actions for the transaction import, accepted from the {@code CLIENT_MANAGEMENT} audit
 * source. Runs record {@code STARTED} and {@code COMPLETED}. {@code TRANSACTION_IMPORT_RUN} and
 * {@code TRANSACTION_IMPORT_CURSOR_RESET} are no longer written (the cursor reset went with the JSON
 * change stream), but stored outbox rows may hold them and are still read and delivered, so they
 * stay until a migration has removed those rows.
 */
public enum ImportAuditAction {
    TRANSACTION_IMPORT_STARTED,
    TRANSACTION_IMPORT_COMPLETED,
    TRANSACTION_IMPORT_RUN,
    TRANSACTION_IMPORT_CURSOR_RESET
}

package com.scrooge.crm.clientmanagement.domain.migration;

/** Identifies a non-account source dataset recorded in the migration outbox ledger. */
public enum AccountMigrationRowType {
    AUDIT,
    RESERVATION,
    NOTIFICATION
}

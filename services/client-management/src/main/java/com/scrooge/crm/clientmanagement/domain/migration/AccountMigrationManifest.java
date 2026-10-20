package com.scrooge.crm.clientmanagement.domain.migration;

import java.time.Instant;

/**
 * Operator-facing summary of one account-migration run.
 *
 * <p>
 * It carries counts, aggregate content digests, the source identity, and the run instant only. It
 * never carries an account or client identifier, timestamp, currency, branch, or any other payload
 * value, so it is safe to record as evidence.
 */
public record AccountMigrationManifest(
    String sourceSystem,
    String legalEntityId,
    Instant migratedAt,
    AccountMigrationDatasetSummary accounts,
    AccountMigrationDatasetSummary audits,
    AccountMigrationDatasetSummary reservations,
    AccountMigrationDatasetSummary notifications
) {
}

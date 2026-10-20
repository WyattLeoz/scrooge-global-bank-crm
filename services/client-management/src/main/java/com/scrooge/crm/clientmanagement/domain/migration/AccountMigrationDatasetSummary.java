package com.scrooge.crm.clientmanagement.domain.migration;

/** Payload-free counts and digest for one migration dataset. */
public record AccountMigrationDatasetSummary(
    int sourceCount,
    int migratedCount,
    int verifiedCount,
    String aggregateDigest
) {
}

package com.scrooge.crm.clientmanagement.domain.migration;

import java.util.Optional;
import java.util.UUID;

/**
 * Target-side access to the migration ledger. Keeping the ledger behind its own seam lets the
 * migrator's idempotency and conflict rules be proven without a database and keeps the ledger write
 * inside the same controlled target transaction boundary as the migrated rows.
 */
public interface AccountMigrationLedgerStore {

    Optional<AccountMigrationLedgerEntry> findBySource(String sourceSystem, UUID sourceAccountId);

    void save(AccountMigrationLedgerEntry entry);

    long countByLegalEntityIdAndSourceSystem(String legalEntityId, String sourceSystem);
}

package com.scrooge.crm.clientmanagement.domain.migration;

import java.util.Optional;
import java.util.UUID;

public interface AccountMigrationOutboxLedgerStore {

    Optional<AccountMigrationOutboxLedgerEntry> findBySource(
        String sourceSystem, AccountMigrationRowType rowType, UUID sourceRowId);

    void save(AccountMigrationOutboxLedgerEntry entry);
}

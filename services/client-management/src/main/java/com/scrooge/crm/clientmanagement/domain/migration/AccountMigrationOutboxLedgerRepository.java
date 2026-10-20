package com.scrooge.crm.clientmanagement.domain.migration;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountMigrationOutboxLedgerRepository
    extends JpaRepository<AccountMigrationOutboxLedgerEntry, UUID> {

    Optional<AccountMigrationOutboxLedgerEntry> findBySourceSystemAndSourceRowTypeAndSourceRowId(
        String sourceSystem, AccountMigrationRowType sourceRowType, UUID sourceRowId);
}

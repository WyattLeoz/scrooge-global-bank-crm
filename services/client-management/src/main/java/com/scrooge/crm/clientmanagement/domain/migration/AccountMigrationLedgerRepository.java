package com.scrooge.crm.clientmanagement.domain.migration;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountMigrationLedgerRepository extends JpaRepository<AccountMigrationLedgerEntry, UUID> {

    Optional<AccountMigrationLedgerEntry> findBySourceSystemAndSourceAccountId(String sourceSystem, UUID sourceAccountId);

    long countByLegalEntityIdAndSourceSystem(String legalEntityId, String sourceSystem);
}

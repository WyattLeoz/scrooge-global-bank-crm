package com.scrooge.crm.clientmanagement.infrastructure.consolidation;

import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationConflictException;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationLedgerEntry;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationLedgerRepository;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationLedgerStore;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/**
 * Target-side migration-ledger access backed by {@link AccountMigrationLedgerRepository}, so ledger
 * writes participate in the migrator's controlled JPA transaction.
 *
 * <p>
 * A ledger write that violates the {@code (source_system, source_account_id)} uniqueness is surfaced
 * as a conflict with the account identifier rather than overwriting the verified entry.
 */
@Component
public class JpaAccountMigrationLedgerStore implements AccountMigrationLedgerStore {

    private final AccountMigrationLedgerRepository repository;

    public JpaAccountMigrationLedgerStore(AccountMigrationLedgerRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<AccountMigrationLedgerEntry> findBySource(String sourceSystem, UUID sourceAccountId) {
        return repository.findBySourceSystemAndSourceAccountId(sourceSystem, sourceAccountId);
    }

    @Override
    public void save(AccountMigrationLedgerEntry entry) {
        try {
            repository.saveAndFlush(entry);
        } catch (DataIntegrityViolationException violation) {
            throw new AccountMigrationConflictException(entry.sourceAccountId().toString(),
                "migration ledger already records source account " + entry.sourceAccountId());
        }
    }

    @Override
    public long countByLegalEntityIdAndSourceSystem(String legalEntityId, String sourceSystem) {
        return repository.countByLegalEntityIdAndSourceSystem(legalEntityId, sourceSystem);
    }
}

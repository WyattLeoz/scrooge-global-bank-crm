package com.scrooge.crm.clientmanagement.infrastructure.consolidation;

import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationConflictException;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationOutboxLedgerEntry;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationOutboxLedgerRepository;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationOutboxLedgerStore;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationRowType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

@Component
public class JpaAccountMigrationOutboxLedgerStore implements AccountMigrationOutboxLedgerStore {

    private final AccountMigrationOutboxLedgerRepository repository;

    public JpaAccountMigrationOutboxLedgerStore(AccountMigrationOutboxLedgerRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<AccountMigrationOutboxLedgerEntry> findBySource(
        String sourceSystem, AccountMigrationRowType rowType, UUID sourceRowId
    ) {
        return repository.findBySourceSystemAndSourceRowTypeAndSourceRowId(sourceSystem, rowType, sourceRowId);
    }

    @Override
    public void save(AccountMigrationOutboxLedgerEntry entry) {
        try {
            repository.saveAndFlush(entry);
        } catch (DataIntegrityViolationException violation) {
            throw new AccountMigrationConflictException(entry.sourceRowId().toString(),
                "migration ledger already records source row " + entry.sourceRowId());
        }
    }
}

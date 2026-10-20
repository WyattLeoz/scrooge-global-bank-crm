package com.scrooge.crm.clientmanagement.domain.migration;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountReservationCommitCommand;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.migration.AccountAuditSourceRow;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationConflictException;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationLedgerEntry;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationLedgerStore;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationManifest;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationOutboxLedgerEntry;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationOutboxLedgerStore;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationRowType;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationSource;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrator;
import com.scrooge.crm.clientmanagement.domain.migration.AccountNotificationSourceRow;
import com.scrooge.crm.clientmanagement.domain.migration.AccountReservationSourceRow;
import com.scrooge.crm.clientmanagement.domain.migration.AccountSourceRow;
import com.scrooge.crm.clientmanagement.domain.migration.AccountTargetStore;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationDeliveryState;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationEventType;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutbox;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit proof for the one-shot account migrator's idempotency, conflict, and preservation rules,
 * using in-memory fakes for the ledger and target stores so the behavior is observed at the seam
 * without a database.
 */
class AccountMigratorTest {

    private static final String SOURCE_SYSTEM = "ACCOUNT-MANAGEMENT";
    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final Instant NOW = Instant.parse("2026-10-11T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final FakeLedgerStore ledger = new FakeLedgerStore();
    private final FakeOutboxLedgerStore outboxLedger = new FakeOutboxLedgerStore();
    private final FakeTargetStore target = new FakeTargetStore();
    private final AccountMigrator migrator = new AccountMigrator(ledger, outboxLedger, target, CLOCK);

    @Test
    void migratesAccountsPreservingIdentityTimestampsVersionCurrencyLifecycleAndSoftDeletion() {
        UUID activeId = UUID.randomUUID();
        UUID deletedId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        FakeSource source = new FakeSource(SOURCE_SYSTEM, ENTITY);
        source.accounts.add(account(activeId, clientId, "Savings", "Active", null, 0));
        source.accounts.add(account(deletedId, clientId, "Current", "Closed", NOW.minusSeconds(60), 3));

        AccountMigrationManifest manifest = migrator.migrate(source);

        Account migrated = target.accounts.get(activeId);
        assertThat(migrated.accountId()).isEqualTo(activeId);
        assertThat(migrated.clientId()).isEqualTo(clientId);
        assertThat(migrated.legalEntityId()).isEqualTo(ENTITY);
        assertThat(migrated.accountType()).isEqualTo("Savings");
        assertThat(migrated.accountStatus()).isEqualTo("Active");
        assertThat(migrated.openingDate()).isEqualTo(LocalDate.parse("2026-09-12"));
        assertThat(migrated.initialDeposit()).isEqualByComparingTo(new BigDecimal("10.0000"));
        assertThat(migrated.currency()).isEqualTo("SGD");
        assertThat(migrated.branchId()).isEqualTo("SG-01");
        assertThat(migrated.createdAt()).isEqualTo(NOW.minusSeconds(120));
        assertThat(migrated.deletedAt()).isNull();
        assertThat(migrated.recordVersion()).isZero();

        Account deleted = target.accounts.get(deletedId);
        assertThat(deleted.deletedAt()).isEqualTo(NOW.minusSeconds(60));
        assertThat(deleted.recordVersion()).isEqualTo(3);

        assertThat(manifest.accounts().sourceCount()).isEqualTo(2);
        assertThat(manifest.accounts().migratedCount()).isEqualTo(2);
        assertThat(manifest.accounts().verifiedCount()).isZero();
        assertThat(source.closed).isTrue();
    }

    @Test
    void rerunIsIdempotentAndVerifiesInsteadOfRewriting() {
        UUID accountId = UUID.randomUUID();
        FakeSource first = new FakeSource(SOURCE_SYSTEM, ENTITY);
        first.accounts.add(account(accountId, UUID.randomUUID(), "Savings", "Active", null, 0));
        migrator.migrate(first);
        Instant migratedAt = ledger.entries.values().iterator().next().migratedAt();

        // Second run against an unchanged snapshot.
        FakeSource second = new FakeSource(SOURCE_SYSTEM, ENTITY);
        second.accounts.add(account(accountId, UUID.randomUUID(), "Savings", "Active", null, 0));
        // The client id differs between runs on purpose: only the immutable account content digest
        // is compared, and it includes client_id, so this must surface as a conflict, not a rewrite.
        assertThatThrownBy(() -> migrator.migrate(second))
            .isInstanceOf(AccountMigrationConflictException.class)
            .satisfies(exception -> assertThat(((AccountMigrationConflictException) exception).identifier())
                .isEqualTo(accountId.toString()));

        // The first run's ledger entry is untouched and no duplicate account row was inserted.
        assertThat(ledger.entries).hasSize(1);
        assertThat(ledger.entries.values().iterator().next().migratedAt()).isEqualTo(migratedAt);
        assertThat(target.accounts).hasSize(1);
    }

    @Test
    void identicalRerunIsANoOpThatReportsVerifiedCount() {
        UUID accountId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        FakeSource first = new FakeSource(SOURCE_SYSTEM, ENTITY);
        first.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));
        migrator.migrate(first);

        FakeSource second = new FakeSource(SOURCE_SYSTEM, ENTITY);
        second.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));
        AccountMigrationManifest manifest = migrator.migrate(second);

        assertThat(manifest.accounts().migratedCount()).isZero();
        assertThat(manifest.accounts().verifiedCount()).isEqualTo(1);
        assertThat(ledger.entries).hasSize(1);
        assertThat(ledger.saveCount).isEqualTo(1);
    }

    @Test
    void conflictingTargetRowAbortsAndReportsIdentifierWithoutOverwriting() {
        UUID accountId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        // A target row already exists with the same identifier but different content and no ledger.
        Account existing = new Account(accountId, clientId, ENTITY, "Savings", "Frozen",
            LocalDate.parse("2020-01-01"), new BigDecimal("1.0000"), "SGD", "SG-99", NOW.minusSeconds(500));
        target.accounts.put(accountId, existing);

        FakeSource source = new FakeSource(SOURCE_SYSTEM, ENTITY);
        source.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));

        assertThatThrownBy(() -> migrator.migrate(source))
            .isInstanceOf(AccountMigrationConflictException.class)
            .satisfies(exception -> assertThat(((AccountMigrationConflictException) exception).identifier())
                .isEqualTo(accountId.toString()));

        // The conflicting target row was not overwritten.
        assertThat(target.accounts.get(accountId).accountStatus()).isEqualTo("Frozen");
        assertThat(target.accounts.get(accountId).branchId()).isEqualTo("SG-99");
        assertThat(ledger.entries).isEmpty();
        assertThat(source.closed).isTrue();
    }

    @Test
    void changedSourceRowAbortsRerun() {
        UUID accountId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        FakeSource first = new FakeSource(SOURCE_SYSTEM, ENTITY);
        first.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));
        migrator.migrate(first);

        FakeSource changed = new FakeSource(SOURCE_SYSTEM, ENTITY);
        changed.accounts.add(account(accountId, clientId, "Savings", "Frozen", null, 0));

        assertThatThrownBy(() -> migrator.migrate(changed))
            .isInstanceOf(AccountMigrationConflictException.class);
        // The stored target content is unchanged by the aborted run.
        assertThat(target.accounts.get(accountId).accountStatus()).isEqualTo("Active");
    }

    @Test
    void ledgerRerunRejectsChangedTargetAndLegalEntityMismatch() {
        UUID accountId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        FakeSource first = new FakeSource(SOURCE_SYSTEM, ENTITY);
        first.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));
        migrator.migrate(first);

        target.accounts.put(accountId, Account.reconstruct(
            accountId, clientId, "SG-WRONG-ENTITY", "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), "SGD", "SG-01",
            NOW.minusSeconds(120), null, 0));

        FakeSource rerun = new FakeSource(SOURCE_SYSTEM, ENTITY);
        rerun.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));

        assertThatThrownBy(() -> migrator.migrate(rerun))
            .isInstanceOf(AccountMigrationConflictException.class)
            .satisfies(exception -> assertThat(((AccountMigrationConflictException) exception).identifier())
                .isEqualTo(accountId.toString()));
    }

    @Test
    void migratesUndeliveredAuditOutboxPreservingDeliveryIntent() {
        UUID eventId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        FakeSource source = new FakeSource(SOURCE_SYSTEM, ENTITY);
        source.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));
        source.audits.add(new AccountAuditSourceRow(eventId, "op-1", "corr-1", "actor-1", clientId, accountId,
            "ACCOUNT_CREATED", "SUCCEEDED", NOW.minusSeconds(30), null, 2,
            AccountAuditDeliveryStatus.PENDING, NOW, null, null, 1));

        AccountMigrationManifest manifest = migrator.migrate(source);

        AccountAuditOutbox migrated = target.audits.get(eventId);
        assertThat(migrated.eventId()).isEqualTo(eventId);
        assertThat(migrated.deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.PENDING);
        assertThat(migrated.deliveredAt()).isNull();
        assertThat(migrated.attempts()).isEqualTo(2);
        assertThat(migrated.redriveCount()).isEqualTo(1);
        assertThat(manifest.audits().sourceCount()).isEqualTo(1);
        assertThat(manifest.audits().migratedCount()).isEqualTo(1);
        assertThat(outboxLedger.entries).hasSize(1);
    }

    @Test
    void rerunRejectsChangedAuditTargetInsteadOfTrustingItsIdentifier() {
        UUID eventId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        FakeSource first = new FakeSource(SOURCE_SYSTEM, ENTITY);
        first.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));
        first.audits.add(new AccountAuditSourceRow(eventId, "op-1", "corr-1", "actor-1", clientId, accountId,
            "ACCOUNT_CREATED", "SUCCEEDED", NOW.minusSeconds(30), null, 2,
            AccountAuditDeliveryStatus.PENDING, NOW, null, null, 1));
        migrator.migrate(first);

        target.audits.put(eventId, AccountAuditOutbox.reconstruct(
            eventId, "op-tampered", "corr-1", "actor-1", clientId, accountId,
            "ACCOUNT_CREATED", "SUCCEEDED", NOW.minusSeconds(30), null, 2,
            AccountAuditDeliveryStatus.PENDING, NOW, null, null, 1));

        FakeSource rerun = new FakeSource(SOURCE_SYSTEM, ENTITY);
        rerun.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));
        rerun.audits.add(first.audits.getFirst());

        assertThatThrownBy(() -> migrator.migrate(rerun))
            .isInstanceOf(AccountMigrationConflictException.class)
            .satisfies(exception -> assertThat(((AccountMigrationConflictException) exception).identifier())
                .isEqualTo(eventId.toString()));
    }

    @Test
    void rerunRejectsMissingAuditTargetRecordedByTheLedger() {
        UUID eventId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        FakeSource first = new FakeSource(SOURCE_SYSTEM, ENTITY);
        first.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));
        first.audits.add(new AccountAuditSourceRow(eventId, "op-1", "corr-1", "actor-1", clientId, accountId,
            "ACCOUNT_CREATED", "SUCCEEDED", NOW.minusSeconds(30), null, 0,
            AccountAuditDeliveryStatus.PENDING, NOW, null, null, 0));
        migrator.migrate(first);
        target.audits.remove(eventId);

        FakeSource rerun = new FakeSource(SOURCE_SYSTEM, ENTITY);
        rerun.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));
        rerun.audits.add(first.audits.getFirst());

        assertThatThrownBy(() -> migrator.migrate(rerun))
            .isInstanceOf(AccountMigrationConflictException.class)
            .satisfies(exception -> assertThat(((AccountMigrationConflictException) exception).identifier())
                .isEqualTo(eventId.toString()));
    }

    @Test
    void outboxConflictIsPreflightedBeforeAnyAccountOrLedgerWrite() {
        UUID eventId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        target.audits.put(eventId, AccountAuditOutbox.reconstruct(
            eventId, "different", "corr-1", "actor-1", clientId, accountId,
            "ACCOUNT_CREATED", "SUCCEEDED", NOW, null, 0,
            AccountAuditDeliveryStatus.PENDING, NOW, null, null, 0));
        FakeSource source = new FakeSource(SOURCE_SYSTEM, ENTITY);
        source.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));
        source.audits.add(new AccountAuditSourceRow(eventId, "op-1", "corr-1", "actor-1", clientId, accountId,
            "ACCOUNT_CREATED", "SUCCEEDED", NOW, null, 0,
            AccountAuditDeliveryStatus.PENDING, NOW, null, null, 0));

        assertThatThrownBy(() -> migrator.migrate(source))
            .isInstanceOf(AccountMigrationConflictException.class);

        assertThat(target.accounts).isEmpty();
        assertThat(ledger.entries).isEmpty();
        assertThat(outboxLedger.entries).isEmpty();
    }

    @Test
    void migratesReservationCommitAndNotificationOutboxWhenPresent() {
        UUID accountId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        UUID commandId = UUID.randomUUID();
        UUID reservationId = UUID.randomUUID();
        UUID notificationId = UUID.randomUUID();
        FakeSource source = new FakeSource(SOURCE_SYSTEM, ENTITY);
        source.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));
        source.reservations.add(new AccountReservationSourceRow(commandId, reservationId, "corr-2",
            NOW.minusSeconds(40), null, 0));
        source.notifications.add(new AccountNotificationSourceRow(notificationId, "op-2", "corr-2", clientId,
            accountId, AccountNotificationEventType.ACCOUNT_CREATED, NOW.minusSeconds(40),
            "source-preserved-key",
            AccountNotificationDeliveryState.PENDING, 0, NOW.minusSeconds(40),
            NOW.minusSeconds(40), null, null));

        AccountMigrationManifest manifest = migrator.migrate(source);

        AccountReservationCommitCommand command = target.reservations.get(commandId);
        assertThat(command.reservationId()).isEqualTo(reservationId);
        assertThat(command.isPending()).isTrue();
        AccountNotificationOutbox notification = target.notifications.get(notificationId);
        assertThat(notification.eventId()).isEqualTo(notificationId);
        assertThat(notification.deduplicationKey()).isEqualTo("source-preserved-key");
        assertThat(notification.deliveryState()).isEqualTo(AccountNotificationDeliveryState.PENDING);
        assertThat(manifest.reservations().migratedCount()).isEqualTo(1);
        assertThat(manifest.notifications().migratedCount()).isEqualTo(1);
    }

    @Test
    void partialRunThenRestartDoesNotDuplicateOrSkip() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        FakeSource partial = new FakeSource(SOURCE_SYSTEM, ENTITY);
        partial.accounts.add(account(first, clientId, "Savings", "Active", null, 0));
        migrator.migrate(partial);

        FakeSource full = new FakeSource(SOURCE_SYSTEM, ENTITY);
        full.accounts.add(account(first, clientId, "Savings", "Active", null, 0));
        full.accounts.add(account(second, clientId, "Current", "Active", null, 0));
        AccountMigrationManifest manifest = migrator.migrate(full);

        assertThat(target.accounts).containsOnlyKeys(first, second);
        assertThat(manifest.accounts().migratedCount()).isEqualTo(1);
        assertThat(manifest.accounts().verifiedCount()).isEqualTo(1);
        assertThat(ledger.entries).hasSize(2);
    }

    @Test
    void manifestExposesCountsAndDigestsButNoAccountOrClientPayload() {
        UUID clientId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        FakeSource source = new FakeSource(SOURCE_SYSTEM, ENTITY);
        source.accounts.add(account(accountId, clientId, "Savings", "Active", null, 0));
        source.audits.add(new AccountAuditSourceRow(UUID.randomUUID(), "op-1", "corr-1", "actor-1", clientId,
            accountId, "ACCOUNT_CREATED", "SUCCEEDED", NOW, null, 0,
            AccountAuditDeliveryStatus.PENDING, NOW, null, null, 0));

        AccountMigrationManifest manifest = migrator.migrate(source);

        assertThat(manifest.sourceSystem()).isEqualTo(SOURCE_SYSTEM);
        assertThat(manifest.legalEntityId()).isEqualTo(ENTITY);
        assertThat(manifest.accounts().aggregateDigest()).matches("^[0-9a-f]{64}$");
        assertThat(manifest.audits().aggregateDigest()).matches("^[0-9a-f]{64}$");
        assertThat(manifest.toString())
            .doesNotContain(accountId.toString())
            .doesNotContain(clientId.toString())
            .doesNotContain("SG-01");
    }

    private static AccountSourceRow account(
        UUID accountId, UUID clientId, String type, String status, Instant deletedAt, long version
    ) {
        return new AccountSourceRow(SOURCE_SYSTEM, ENTITY, accountId, clientId, type, status,
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), "SGD", "SG-01",
            NOW.minusSeconds(120), deletedAt, version);
    }

    /** Minimal in-memory source snapshot; records close so leak-freedom is observable. */
    private static final class FakeSource implements AccountMigrationSource {

        private final String sourceSystem;
        private final String legalEntityId;
        private final List<AccountSourceRow> accounts = new ArrayList<>();
        private final List<AccountAuditSourceRow> audits = new ArrayList<>();
        private final List<AccountReservationSourceRow> reservations = new ArrayList<>();
        private final List<AccountNotificationSourceRow> notifications = new ArrayList<>();
        private boolean closed;

        private FakeSource(String sourceSystem, String legalEntityId) {
            this.sourceSystem = sourceSystem;
            this.legalEntityId = legalEntityId;
        }

        @Override
        public String sourceSystem() {
            return sourceSystem;
        }

        @Override
        public String legalEntityId() {
            return legalEntityId;
        }

        @Override
        public List<AccountSourceRow> accounts() {
            return accounts;
        }

        @Override
        public List<AccountAuditSourceRow> auditOutbox() {
            return audits;
        }

        @Override
        public List<AccountReservationSourceRow> reservationOutbox() {
            return reservations;
        }

        @Override
        public List<AccountNotificationSourceRow> notificationOutbox() {
            return notifications;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static final class FakeLedgerStore implements AccountMigrationLedgerStore {

        private final Map<UUID, AccountMigrationLedgerEntry> entries = new LinkedHashMap<>();
        private int saveCount;

        @Override
        public Optional<AccountMigrationLedgerEntry> findBySource(String sourceSystem, UUID sourceAccountId) {
            return Optional.ofNullable(entries.get(sourceAccountId));
        }

        @Override
        public void save(AccountMigrationLedgerEntry entry) {
            entries.put(entry.sourceAccountId(), entry);
            saveCount++;
        }

        @Override
        public long countByLegalEntityIdAndSourceSystem(String legalEntityId, String sourceSystem) {
            return entries.size();
        }
    }

    private static final class FakeOutboxLedgerStore implements AccountMigrationOutboxLedgerStore {

        private final Map<String, AccountMigrationOutboxLedgerEntry> entries = new LinkedHashMap<>();

        @Override
        public Optional<AccountMigrationOutboxLedgerEntry> findBySource(
            String sourceSystem, AccountMigrationRowType rowType, UUID sourceRowId
        ) {
            return Optional.ofNullable(entries.get(rowType + ":" + sourceRowId));
        }

        @Override
        public void save(AccountMigrationOutboxLedgerEntry entry) {
            entries.put(entry.sourceRowType() + ":" + entry.sourceRowId(), entry);
        }
    }

    private static final class FakeTargetStore implements AccountTargetStore {

        private final Map<UUID, Account> accounts = new LinkedHashMap<>();
        private final Map<UUID, AccountAuditOutbox> audits = new LinkedHashMap<>();
        private final Map<UUID, AccountReservationCommitCommand> reservations = new LinkedHashMap<>();
        private final Map<UUID, AccountNotificationOutbox> notifications = new LinkedHashMap<>();

        @Override
        public Optional<Account> findAccount(UUID accountId) {
            return Optional.ofNullable(accounts.get(accountId));
        }

        @Override
        public void insertAccount(Account account) {
            accounts.put(account.accountId(), account);
        }

        @Override
        public Optional<AccountAuditOutbox> findAuditOutbox(UUID eventId) {
            return Optional.ofNullable(audits.get(eventId));
        }

        @Override
        public void insertAuditOutbox(AccountAuditOutbox outbox) {
            audits.put(outbox.eventId(), outbox);
        }

        @Override
        public Optional<AccountReservationCommitCommand> findReservationCommit(UUID commandId) {
            return Optional.ofNullable(reservations.get(commandId));
        }

        @Override
        public void insertReservationCommit(AccountReservationCommitCommand command) {
            reservations.put(command.commandId(), command);
        }

        @Override
        public Optional<AccountNotificationOutbox> findNotificationOutbox(UUID eventId) {
            return Optional.ofNullable(notifications.get(eventId));
        }

        @Override
        public void insertNotificationOutbox(AccountNotificationOutbox outbox) {
            notifications.put(outbox.eventId(), outbox);
        }
    }
}

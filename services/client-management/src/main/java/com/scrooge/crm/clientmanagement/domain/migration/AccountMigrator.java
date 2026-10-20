package com.scrooge.crm.clientmanagement.domain.migration;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountReservationCommitCommand;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutbox;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One-shot, identifier-preserving migration of account ownership and pending coordination state. */
@Service
public class AccountMigrator {

    private final AccountMigrationLedgerStore accountLedger;
    private final AccountMigrationOutboxLedgerStore outboxLedger;
    private final AccountTargetStore target;
    private final Clock clock;

    public AccountMigrator(
        AccountMigrationLedgerStore accountLedger,
        AccountMigrationOutboxLedgerStore outboxLedger,
        AccountTargetStore target,
        Clock clock
    ) {
        this.accountLedger = accountLedger;
        this.outboxLedger = outboxLedger;
        this.target = target;
        this.clock = clock;
    }

    /** Preflights the complete snapshot before applying all staged rows and digest evidence. */
    @Transactional
    public AccountMigrationManifest migrate(AccountMigrationSource source) {
        try {
            String sourceSystem = source.sourceSystem();
            String legalEntityId = source.legalEntityId();
            List<AccountSourceRow> accounts = sorted(source.accounts(), AccountSourceRow::accountId);
            List<AccountAuditSourceRow> audits = sorted(source.auditOutbox(), AccountAuditSourceRow::eventId);
            List<AccountReservationSourceRow> reservations = sorted(
                source.reservationOutbox(), AccountReservationSourceRow::commandId);
            List<AccountNotificationSourceRow> notifications = sorted(
                source.notificationOutbox(), AccountNotificationSourceRow::eventId);

            AccountPreflight accountPreflight = preflightAccounts(sourceSystem, legalEntityId, accounts);

            OutboxPreflight<AccountAuditSourceRow> auditPreflight = preflightOutboxes(
                sourceSystem, legalEntityId, new OutboxDataset<>(AccountMigrationRowType.AUDIT, audits,
                    AccountAuditSourceRow::eventId, row -> AccountMigrationAuditRecord.from(row).digest(),
                    target::findAuditOutbox, row -> AccountMigrationAuditRecord.from(row).digest()));
            OutboxPreflight<AccountReservationSourceRow> reservationPreflight = preflightOutboxes(
                sourceSystem, legalEntityId, new OutboxDataset<>(AccountMigrationRowType.RESERVATION, reservations,
                    AccountReservationSourceRow::commandId,
                    row -> AccountMigrationReservationRecord.from(row).digest(), target::findReservationCommit,
                    row -> AccountMigrationReservationRecord.from(row).digest()));
            OutboxPreflight<AccountNotificationSourceRow> notificationPreflight = preflightOutboxes(
                sourceSystem, legalEntityId, new OutboxDataset<>(AccountMigrationRowType.NOTIFICATION, notifications,
                    AccountNotificationSourceRow::eventId,
                    row -> AccountMigrationNotificationRecord.from(row).digest(), target::findNotificationOutbox,
                    row -> AccountMigrationNotificationRecord.from(row).digest()));

            accountPreflight.toInsert().stream().map(AccountMigrator::reconstruct).forEach(target::insertAccount);
            accountPreflight.evidence().forEach(accountLedger::save);
            auditPreflight.toInsert().stream().map(AccountMigrator::reconstruct).forEach(target::insertAuditOutbox);
            reservationPreflight.toInsert().stream().map(AccountMigrator::reconstruct)
                .forEach(target::insertReservationCommit);
            notificationPreflight.toInsert().stream().map(AccountMigrator::reconstruct)
                .forEach(target::insertNotificationOutbox);
            auditPreflight.evidence().forEach(outboxLedger::save);
            reservationPreflight.evidence().forEach(outboxLedger::save);
            notificationPreflight.evidence().forEach(outboxLedger::save);

            return new AccountMigrationManifest(sourceSystem, legalEntityId, clock.instant(),
                summary(accounts.size(), accountPreflight.toInsert().size(), accountPreflight.verifiedCount(),
                    accountPreflight.digests()),
                summary(audits.size(), auditPreflight.toInsert().size(), auditPreflight.verifiedCount(),
                    auditPreflight.digests()),
                summary(reservations.size(), reservationPreflight.toInsert().size(),
                    reservationPreflight.verifiedCount(), reservationPreflight.digests()),
                summary(notifications.size(), notificationPreflight.toInsert().size(),
                    notificationPreflight.verifiedCount(), notificationPreflight.digests()));
        } finally {
            source.close();
        }
    }

    private AccountPreflight preflightAccounts(
        String sourceSystem, String legalEntityId, List<AccountSourceRow> rows
    ) {
        List<AccountSourceRow> toInsert = new ArrayList<>();
        List<AccountMigrationLedgerEntry> evidence = new ArrayList<>();
        List<String> digests = new ArrayList<>(rows.size());
        int verified = 0;
        for (AccountSourceRow row : rows) {
            AccountMigrationAccountRecord sourceRecord = AccountMigrationAccountRecord.from(row);
            String digest = sourceRecord.digest();
            digests.add(digest);
            Optional<AccountMigrationLedgerEntry> entry = accountLedger.findBySource(sourceSystem, row.accountId());
            Optional<Account> existing = target.findAccount(row.accountId());
            if (entry.isPresent()) {
                requireAccountEvidence(entry.get(), legalEntityId, row.accountId(), digest);
                requireAccountMatch(row.accountId(), sourceRecord, AccountMigrationAccountRecord.from(
                    existing.orElseThrow(() -> conflict(row.accountId(), "verified target is missing"))));
                verified++;
            } else if (existing.isPresent()) {
                requireAccountMatch(row.accountId(), sourceRecord, AccountMigrationAccountRecord.from(existing.get()));
                evidence.add(accountEvidence(sourceSystem, legalEntityId, row.accountId(), digest));
                verified++;
            } else {
                toInsert.add(row);
                evidence.add(accountEvidence(sourceSystem, legalEntityId, row.accountId(), digest));
            }
        }
        return new AccountPreflight(toInsert, evidence, digests, verified);
    }

    private <S, T> OutboxPreflight<S> preflightOutboxes(
        String sourceSystem, String legalEntityId, OutboxDataset<S, T> dataset
    ) {
        List<S> toInsert = new ArrayList<>();
        List<AccountMigrationOutboxLedgerEntry> evidence = new ArrayList<>();
        List<String> digests = new ArrayList<>(dataset.rows().size());
        int verified = 0;
        for (S row : dataset.rows()) {
            UUID rowId = dataset.identifier().apply(row);
            String digest = dataset.sourceDigest().apply(row);
            digests.add(digest);
            Optional<AccountMigrationOutboxLedgerEntry> entry =
                outboxLedger.findBySource(sourceSystem, dataset.rowType(), rowId);
            Optional<T> existing = dataset.findTarget().apply(rowId);
            if (entry.isPresent()) {
                requireOutboxEvidence(entry.get(), legalEntityId, dataset.rowType(), rowId, digest);
                requireDigest(rowId, digest, dataset.targetDigest().apply(existing.orElseThrow(
                    () -> conflict(rowId, "verified target is missing"))));
                verified++;
            } else if (existing.isPresent()) {
                requireDigest(rowId, digest, dataset.targetDigest().apply(existing.get()));
                evidence.add(outboxEvidence(sourceSystem, legalEntityId, dataset.rowType(), rowId, digest));
                verified++;
            } else {
                toInsert.add(row);
                evidence.add(outboxEvidence(sourceSystem, legalEntityId, dataset.rowType(), rowId, digest));
            }
        }
        return new OutboxPreflight<>(toInsert, evidence, digests, verified);
    }

    private static void requireAccountEvidence(
        AccountMigrationLedgerEntry entry, String legalEntityId, UUID rowId, String digest
    ) {
        if (!entry.legalEntityId().equals(legalEntityId) || !entry.targetAccountId().equals(rowId)
            || !entry.contentDigest().equals(digest)) {
            throw conflict(rowId, "account ledger evidence differs from the source");
        }
    }

    private static void requireOutboxEvidence(
        AccountMigrationOutboxLedgerEntry entry, String legalEntityId, AccountMigrationRowType rowType,
        UUID rowId, String digest
    ) {
        if (!entry.legalEntityId().equals(legalEntityId) || entry.sourceRowType() != rowType
            || !entry.targetRowId().equals(rowId) || !entry.contentDigest().equals(digest)) {
            throw conflict(rowId, "outbox ledger evidence differs from the source");
        }
    }

    private static void requireDigest(UUID rowId, String sourceDigest, String targetDigest) {
        if (!sourceDigest.equals(targetDigest)) {
            throw conflict(rowId, "target content differs from the source");
        }
    }

    private static void requireAccountMatch(
        UUID rowId, AccountMigrationAccountRecord source, AccountMigrationAccountRecord target
    ) {
        if (!source.equals(target)) {
            throw conflict(rowId, "target content or legal entity differs from the source");
        }
    }

    private AccountMigrationLedgerEntry accountEvidence(
        String sourceSystem, String legalEntityId, UUID accountId, String digest
    ) {
        return new AccountMigrationLedgerEntry(
            sourceSystem, legalEntityId, accountId, accountId, digest, clock.instant());
    }

    private AccountMigrationOutboxLedgerEntry outboxEvidence(
        String sourceSystem, String legalEntityId, AccountMigrationRowType rowType, UUID rowId, String digest
    ) {
        return new AccountMigrationOutboxLedgerEntry(
            sourceSystem, legalEntityId, rowType, rowId, rowId, digest, clock.instant());
    }

    private static AccountMigrationDatasetSummary summary(
        int sourceCount, int migratedCount, int verifiedCount, List<String> digests
    ) {
        return new AccountMigrationDatasetSummary(
            sourceCount, migratedCount, verifiedCount, AccountMigrationDigest.aggregateDigest(digests));
    }

    private static Account reconstruct(AccountSourceRow row) {
        return Account.reconstruct(row.accountId(), row.clientId(), row.legalEntityId(), row.accountType(),
            row.accountStatus(), row.openingDate(), row.initialDeposit(), row.currency(), row.branchId(),
            row.createdAt(), row.deletedAt(), row.recordVersion());
    }

    private static AccountAuditOutbox reconstruct(AccountAuditSourceRow row) {
        return AccountAuditOutbox.reconstruct(row.eventId(), row.operationId(), row.correlationId(), row.actorId(),
            row.clientId(), row.accountId(), row.action(), row.outcome(), row.occurredAt(), row.deliveredAt(),
            row.attempts(), row.deliveryStatus(), row.nextAttemptAt(), row.lastErrorCategory(), row.failedAt(),
            row.redriveCount());
    }

    private static AccountReservationCommitCommand reconstruct(AccountReservationSourceRow row) {
        return AccountReservationCommitCommand.reconstruct(row.commandId(), row.reservationId(),
            row.correlationId(), row.createdAt(), row.completedAt(), row.attempts());
    }

    private static AccountNotificationOutbox reconstruct(AccountNotificationSourceRow row) {
        return AccountNotificationOutbox.reconstruct(row.eventId(), row.operationId(), row.correlationId(),
            row.clientId(), row.accountId(), row.eventType(), row.occurredAt(), row.deduplicationKey(),
            row.deliveryState(), row.attemptCount(), row.createdAt(), row.availableAt(), row.lastAttemptAt(),
            row.deliveredAt());
    }

    private static AccountMigrationConflictException conflict(UUID rowId, String reason) {
        return new AccountMigrationConflictException(
            rowId.toString(), "account migration conflict for " + rowId + ": " + reason);
    }

    private static <T> List<T> sorted(List<T> rows, Function<T, UUID> identifier) {
        return rows.stream().sorted(Comparator.comparing(row -> identifier.apply(row).toString())).toList();
    }

    private record AccountPreflight(
        List<AccountSourceRow> toInsert,
        List<AccountMigrationLedgerEntry> evidence,
        List<String> digests,
        int verifiedCount
    ) {
    }

    private record OutboxDataset<S, T>(
        AccountMigrationRowType rowType,
        List<S> rows,
        Function<S, UUID> identifier,
        Function<S, String> sourceDigest,
        Function<UUID, Optional<T>> findTarget,
        Function<T, String> targetDigest
    ) {
    }

    private record OutboxPreflight<S>(
        List<S> toInsert,
        List<AccountMigrationOutboxLedgerEntry> evidence,
        List<String> digests,
        int verifiedCount
    ) {
    }
}

package com.scrooge.crm.clientmanagement.domain.migration;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.UUID;

/** Canonical account projection shared by source and target migration verification. */
public record AccountMigrationAccountRecord(
    String legalEntityId,
    UUID accountId,
    UUID clientId,
    String accountType,
    String accountStatus,
    LocalDate openingDate,
    BigDecimal initialDeposit,
    String currency,
    String branchId,
    Instant createdAt,
    Instant deletedAt,
    long recordVersion
) {

    public static AccountMigrationAccountRecord from(AccountSourceRow row) {
        return new AccountMigrationAccountRecord(row.legalEntityId(), row.accountId(), row.clientId(),
            row.accountType(), row.accountStatus(), row.openingDate(), row.initialDeposit(), row.currency(),
            row.branchId(), row.createdAt(), row.deletedAt(), row.recordVersion());
    }

    public static AccountMigrationAccountRecord from(Account account) {
        return new AccountMigrationAccountRecord(account.legalEntityId(), account.accountId(), account.clientId(),
            account.accountType(), account.accountStatus(), account.openingDate(), account.initialDeposit(),
            account.currency(), account.branchId(), account.createdAt(), account.deletedAt(), account.recordVersion());
    }

    public String digest() {
        return AccountMigrationDigest.recordDigest(Arrays.asList(
            accountId.toString(), clientId.toString(), accountType, accountStatus,
            AccountMigrationDigest.date(openingDate), AccountMigrationDigest.decimal(initialDeposit),
            currency, branchId, AccountMigrationDigest.timestamp(createdAt),
            AccountMigrationDigest.timestamp(deletedAt), Long.toString(recordVersion)));
    }
}

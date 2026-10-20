package com.scrooge.crm.clientmanagement.domain.migration;

import com.scrooge.crm.clientmanagement.domain.account.AccountReservationCommitCommand;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

/** Canonical reservation projection shared by source and target migration verification. */
public record AccountMigrationReservationRecord(
    UUID commandId,
    UUID reservationId,
    String correlationId,
    Instant createdAt,
    Instant completedAt,
    int attempts
) {

    public static AccountMigrationReservationRecord from(AccountReservationSourceRow row) {
        return new AccountMigrationReservationRecord(row.commandId(), row.reservationId(), row.correlationId(),
            row.createdAt(), row.completedAt(), row.attempts());
    }

    public static AccountMigrationReservationRecord from(AccountReservationCommitCommand row) {
        return new AccountMigrationReservationRecord(row.commandId(), row.reservationId(), row.correlationId(),
            row.createdAt(), row.completedAt(), row.attempts());
    }

    public String digest() {
        return AccountMigrationDigest.recordDigest(Arrays.asList(commandId.toString(), reservationId.toString(),
            correlationId, AccountMigrationDigest.timestamp(createdAt),
            AccountMigrationDigest.timestamp(completedAt), Integer.toString(attempts)));
    }
}

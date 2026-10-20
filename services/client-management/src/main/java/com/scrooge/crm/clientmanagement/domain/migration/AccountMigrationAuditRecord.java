package com.scrooge.crm.clientmanagement.domain.migration;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

/** Canonical audit projection shared by source and target migration verification. */
public record AccountMigrationAuditRecord(
    UUID eventId,
    String operationId,
    String correlationId,
    String actorId,
    UUID clientId,
    UUID accountId,
    String action,
    String outcome,
    Instant occurredAt,
    Instant deliveredAt,
    int attempts,
    AccountAuditDeliveryStatus deliveryStatus,
    Instant nextAttemptAt,
    String lastErrorCategory,
    Instant failedAt,
    int redriveCount
) {

    public static AccountMigrationAuditRecord from(AccountAuditSourceRow row) {
        return new AccountMigrationAuditRecord(row.eventId(), row.operationId(), row.correlationId(), row.actorId(),
            row.clientId(), row.accountId(), row.action(), row.outcome(), row.occurredAt(), row.deliveredAt(),
            row.attempts(), row.deliveryStatus(), row.nextAttemptAt(), row.lastErrorCategory(), row.failedAt(),
            row.redriveCount());
    }

    public static AccountMigrationAuditRecord from(AccountAuditOutbox row) {
        return new AccountMigrationAuditRecord(row.eventId(), row.operationId(), row.correlationId(), row.actorId(),
            row.clientId(), row.accountId(), row.action(), row.outcome(), row.occurredAt(), row.deliveredAt(),
            row.attempts(), row.deliveryStatus(), row.nextAttemptAt(), row.lastErrorCategory(), row.failedAt(),
            row.redriveCount());
    }

    public String digest() {
        return AccountMigrationDigest.recordDigest(Arrays.asList(eventId.toString(), operationId, correlationId,
            actorId, clientId.toString(), accountId == null ? null : accountId.toString(), action, outcome,
            AccountMigrationDigest.timestamp(occurredAt), AccountMigrationDigest.timestamp(deliveredAt),
            Integer.toString(attempts), deliveryStatus.name(), AccountMigrationDigest.timestamp(nextAttemptAt),
            lastErrorCategory, AccountMigrationDigest.timestamp(failedAt), Integer.toString(redriveCount)));
    }
}

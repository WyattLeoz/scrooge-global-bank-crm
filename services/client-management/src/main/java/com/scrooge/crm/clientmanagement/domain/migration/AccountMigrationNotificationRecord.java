package com.scrooge.crm.clientmanagement.domain.migration;

import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationDeliveryState;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationEventType;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutbox;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

/** Canonical notification projection shared by source and target migration verification. */
public record AccountMigrationNotificationRecord(
    UUID eventId,
    String operationId,
    String correlationId,
    UUID clientId,
    UUID accountId,
    AccountNotificationEventType eventType,
    Instant occurredAt,
    String deduplicationKey,
    AccountNotificationDeliveryState deliveryState,
    int attemptCount,
    Instant createdAt,
    Instant availableAt,
    Instant lastAttemptAt,
    Instant deliveredAt
) {

    public static AccountMigrationNotificationRecord from(AccountNotificationSourceRow row) {
        return new AccountMigrationNotificationRecord(row.eventId(), row.operationId(), row.correlationId(),
            row.clientId(), row.accountId(), row.eventType(), row.occurredAt(), row.deduplicationKey(),
            row.deliveryState(), row.attemptCount(), row.createdAt(), row.availableAt(), row.lastAttemptAt(),
            row.deliveredAt());
    }

    public static AccountMigrationNotificationRecord from(AccountNotificationOutbox row) {
        return new AccountMigrationNotificationRecord(row.eventId(), row.operationId(), row.correlationId(),
            row.clientId(), row.accountId(), row.eventType(), row.occurredAt(), row.deduplicationKey(),
            row.deliveryState(), row.attemptCount(), row.createdAt(), row.availableAt(), row.lastAttemptAt(),
            row.deliveredAt());
    }

    public String digest() {
        return AccountMigrationDigest.recordDigest(Arrays.asList(eventId.toString(), operationId, correlationId,
            clientId.toString(), accountId.toString(), eventType.name(), AccountMigrationDigest.timestamp(occurredAt),
            deduplicationKey, deliveryState.name(), Integer.toString(attemptCount),
            AccountMigrationDigest.timestamp(createdAt), AccountMigrationDigest.timestamp(availableAt),
            AccountMigrationDigest.timestamp(lastAttemptAt), AccountMigrationDigest.timestamp(deliveredAt)));
    }
}

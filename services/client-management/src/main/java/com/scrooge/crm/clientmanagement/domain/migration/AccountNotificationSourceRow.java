package com.scrooge.crm.clientmanagement.domain.migration;

import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationDeliveryState;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationEventType;
import java.time.Instant;
import java.util.UUID;

/**
 * One notification-intent row read from the retired Account Management source. The source schema
 * recorded no {@code account_notification_outbox} table (notification intent was added only in
 * Client Management), so this seam exists to migrate the table when a source deployment carries it
 * and is otherwise empty.
 */
public record AccountNotificationSourceRow(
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
}

package com.scrooge.crm.clientmanagement.domain.notification;

/**
 * Delivery state of an account notification intent on the consolidated email path. Persisted as a
 * string so the database remains readable, but represented as a closed enum in code.
 */
public enum AccountNotificationDeliveryState {
    PENDING,
    IN_PROGRESS,
    DELIVERED,
    FAILED
}

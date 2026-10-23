package com.scrooge.crm.usermanagement.domain.notification;


/** Delivery lifecycle for a notification outbox row. */
public enum NotificationStatus {
    PENDING,
    CLAIMED,
    DELIVERED,
    SUPERSEDED,
    FAILED
}

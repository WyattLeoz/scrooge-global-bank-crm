package com.scrooge.crm.usermanagement.domain.notification;

import com.scrooge.crm.usermanagement.domain.*;

/** Sanitised result of one notification-provider call. */
public enum NotificationOutcome {
    DELIVERED,
    TRANSIENT,
    REJECTED
}

package com.scrooge.crm.usermanagement.domain.notification;

import java.time.Instant;

/** Provider-neutral delivery boundary. Implementations must return outcomes rather than throw. */
public interface NotificationPort {

    NotificationResult sendEmailChangeCode(String address, String code, Instant expiresAt);

    NotificationResult sendEmailChangedNotice(String address, Instant changedAt);
}

package com.scrooge.crm.usermanagement.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("crm.notification.dispatch")
public record NotificationDispatchProperties(Duration pollInterval) {
    public NotificationDispatchProperties {
        if (pollInterval == null || pollInterval.isNegative() || pollInterval.isZero()) {
            throw new IllegalArgumentException("crm.notification.dispatch.poll-interval must be positive");
        }
    }
}

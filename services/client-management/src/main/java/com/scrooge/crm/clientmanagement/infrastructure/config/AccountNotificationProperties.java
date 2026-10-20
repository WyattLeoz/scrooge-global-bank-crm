package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for consolidating account notification intent onto the existing email outbox.
 * Independent of the audit dispatcher so notification delivery can be enabled without account audit
 * delivery and vice versa.
 */
@ConfigurationProperties(prefix = "crm.client.account-notification.dispatcher")
public record AccountNotificationProperties(
    int batchSize,
    Duration retryBackoff
) {

    public AccountNotificationProperties {
        if (batchSize <= 0) {
            batchSize = 50;
        }
        if (retryBackoff == null || retryBackoff.isZero() || retryBackoff.isNegative()) {
            retryBackoff = Duration.ofSeconds(30);
        }
    }
}

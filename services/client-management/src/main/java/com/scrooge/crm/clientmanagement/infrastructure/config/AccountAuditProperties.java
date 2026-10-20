package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for the consolidated account audit dispatcher and its redrive operations. The
 * legal entity comes from trusted deployment configuration.
 */
@ConfigurationProperties(prefix = "crm.client.account-audit.dispatcher")
public record AccountAuditProperties(
    String legalEntityId,
    int maxDeliveryAttempts,
    Duration backoffBase,
    int batchSize
) {

    public AccountAuditProperties {
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("Account audit dispatcher legal entity ID is required");
        }
        if (maxDeliveryAttempts <= 0) {
            maxDeliveryAttempts = 3;
        }
        if (backoffBase == null || backoffBase.isZero() || backoffBase.isNegative()) {
            backoffBase = Duration.ofSeconds(1);
        }
        if (batchSize <= 0) {
            batchSize = 50;
        }
    }
}

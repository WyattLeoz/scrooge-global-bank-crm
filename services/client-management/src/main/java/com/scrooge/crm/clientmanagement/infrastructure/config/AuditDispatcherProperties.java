package com.scrooge.crm.clientmanagement.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "crm.client.audit.dispatcher")
public record AuditDispatcherProperties(
    int maxDeliveryAttempts,
    long backoffBaseMs,
    int batchSize
) {

    public AuditDispatcherProperties {
        if (maxDeliveryAttempts <= 0) {
            maxDeliveryAttempts = 3;
        }
        if (backoffBaseMs <= 0) {
            backoffBaseMs = 1000;
        }
        if (batchSize <= 0) {
            batchSize = 50;
        }
    }
}

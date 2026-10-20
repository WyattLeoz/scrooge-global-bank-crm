package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "crm.client.business-events")
public record BusinessEventProperties(String busName, String source, String region, String endpointUrl,
    int maxDeliveryAttempts, Duration backoffBase, int batchSize) {
    public BusinessEventProperties {
        if (busName == null || busName.isBlank()) {
            throw new IllegalArgumentException("crm.client.business-events.bus-name is required");
        }
        if (source == null || source.isBlank()) source = "crm.client-management";
        if (maxDeliveryAttempts <= 0) maxDeliveryAttempts = 3;
        if (backoffBase == null || backoffBase.isNegative() || backoffBase.isZero()) {
            backoffBase = Duration.ofSeconds(1);
        }
        if (batchSize <= 0) batchSize = 50;
    }
}

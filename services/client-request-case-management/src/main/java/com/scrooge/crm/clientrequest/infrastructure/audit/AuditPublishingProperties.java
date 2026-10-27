package com.scrooge.crm.clientrequest.infrastructure.audit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("crm.client-request.audit")
public record AuditPublishingProperties(
        boolean enabled,
        String eventBusName,
        String region,
        String legalEntityId,
        Duration pollInterval) {

    public AuditPublishingProperties {
        if (enabled && (eventBusName == null || eventBusName.isBlank())) {
            throw new IllegalArgumentException("audit event-bus-name must be set when publishing is enabled");
        }
        if (enabled && (region == null || region.isBlank())) {
            throw new IllegalArgumentException("audit region must be set when publishing is enabled");
        }
        if (enabled && (legalEntityId == null || legalEntityId.isBlank())) {
            throw new IllegalArgumentException("audit legal-entity-id must be set when publishing is enabled");
        }
        if (pollInterval == null || pollInterval.isNegative() || pollInterval.isZero()) {
            throw new IllegalArgumentException("audit poll-interval must be positive");
        }
    }
}

package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

/**
 * Delivery settings of one audit outbox dispatcher, bound from
 * {@code crm.client.<outbox>.dispatcher.*}. The legal entity comes from trusted deployment
 * configuration.
 */
public record AuditDispatchSettings(
    String legalEntityId,
    int maxDeliveryAttempts,
    Duration backoffBase,
    int batchSize
) {

    public AuditDispatchSettings {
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

    /**
     * @param prefix for example {@code "crm.client.account-audit.dispatcher"}
     * @param name for example {@code "Account audit"}, used in the missing-legal-entity message
     */
    static AuditDispatchSettings bind(Environment environment, String prefix, String name) {
        AuditDispatchSettings settings = Binder.get(environment)
            .bind(prefix, AuditDispatchSettings.class)
            .orElseGet(() -> new AuditDispatchSettings(null, 0, null, 0));
        if (settings.legalEntityId() == null || settings.legalEntityId().isBlank()) {
            throw new IllegalArgumentException(name + " dispatcher legal entity ID is required");
        }
        return settings;
    }
}

package com.scrooge.crm.usermanagement.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/** Optional destination for canonical audit events; absent for local direct-store delivery. */
@ConfigurationProperties("crm.audit-event-bus")
public record AuditEventBusProperties(String name, String region) {

    @ConstructorBinding
    public AuditEventBusProperties {
        // ConfigurationPropertiesScan binds this record even when the conditional
        // EventBridge adapter is disabled. Only a fully absent destination is optional;
        // reject partial or blank configuration rather than silently changing delivery.
        if (name != null || region != null) {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("crm.audit-event-bus.name must be set");
            }
            if (region == null || region.isBlank()) {
                throw new IllegalArgumentException("crm.audit-event-bus.region must be set");
            }
        }
    }
}

package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for the local-only {@code local-console} profile. These values never appear in a
 * production profile; the profile itself is what decides whether the local identity and support
 * wiring exists at all.
 */
@ConfigurationProperties("crm.local-console")
public record LocalConsoleProperties(
    boolean enabled,
    String environment,
    String database,
    String syntheticMarker
) {

    public LocalConsoleProperties {
        environment = blankTo(environment, "local");
        database = blankTo(database, "client_management_validation");
        syntheticMarker = blankTo(syntheticMarker, "SYNTHETIC-DEMO-ONLY");
    }

    /** True only when the profile is explicitly enabled; a missing flag must fail closed. */
    public boolean active() {
        return enabled;
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}

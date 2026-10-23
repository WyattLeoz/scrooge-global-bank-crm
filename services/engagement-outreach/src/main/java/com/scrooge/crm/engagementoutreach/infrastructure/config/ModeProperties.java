package com.scrooge.crm.engagementoutreach.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code crm.outreach.mode}. Deliberately has no default: a deployment that forgets to choose
 * must fail at startup rather than quietly run on demo data.
 */
@ConfigurationProperties("crm.outreach")
public record ModeProperties(OutreachMode mode) {

    public ModeProperties {
        if (mode == null) {
            throw new IllegalStateException("crm.outreach.mode must be set (CRM_OUTREACH_MODE=demo)");
        }
    }
}

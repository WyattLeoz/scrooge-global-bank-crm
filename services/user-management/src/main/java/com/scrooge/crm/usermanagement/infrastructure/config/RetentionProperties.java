package com.scrooge.crm.usermanagement.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Retention guardrails for records owned by User Management.
 *
 * <p>Final audit records, email reservations and minimal deleted-user references have project-lifetime
 * retention. Operational application logs are deliberately a separate deployment concern.
 */
@ConfigurationProperties("crm.retention")
public record RetentionProperties(boolean projectRecordExpiryEnabled, int operationalLogRetentionDays) {

    public static final int CONFIRMED_OPERATIONAL_LOG_RETENTION_DAYS = 30;

    public RetentionProperties {
        if (projectRecordExpiryEnabled) {
            throw new IllegalArgumentException("crm.retention.project-record-expiry-enabled must remain false");
        }
        if (operationalLogRetentionDays != CONFIRMED_OPERATIONAL_LOG_RETENTION_DAYS) {
            throw new IllegalArgumentException("crm.retention.operational-log-retention-days must be "
                    + CONFIRMED_OPERATIONAL_LOG_RETENTION_DAYS);
        }
    }
}

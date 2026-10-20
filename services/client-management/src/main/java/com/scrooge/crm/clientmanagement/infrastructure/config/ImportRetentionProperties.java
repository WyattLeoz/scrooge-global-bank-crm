package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for the scheduled import retention cleanup. Only expired operational import runs and
 * their rejections are purged; import audit intent, transaction read/account audit outboxes, and
 * immutable User Management audit records are never selected by this cleanup.
 */
@ConfigurationProperties(prefix = "crm.client.import-retention")
public record ImportRetentionProperties(
    Duration retention,
    int batchSize
) {

    public ImportRetentionProperties {
        if (retention == null || retention.isZero() || retention.isNegative()) {
            retention = Duration.ofDays(30);
        }
        if (batchSize <= 0) {
            batchSize = 1000;
        }
    }
}

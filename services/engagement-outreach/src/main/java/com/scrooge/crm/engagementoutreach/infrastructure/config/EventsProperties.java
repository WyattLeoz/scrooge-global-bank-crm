package com.scrooge.crm.engagementoutreach.infrastructure.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * {@code crm.outreach.events}: the outbox dispatcher.
 *
 * @param dispatchEnabled run the scheduled dispatcher on this replica (tests turn it off and dispatch by hand)
 * @param batchSize deliveries claimed per round
 * @param maxAttempts after this many failed attempts a delivery is FAILED (dead letter)
 * @param lease how long a claimed delivery is reserved; a replica that dies mid-delivery frees it after this
 * @param deliveryTimeout one delivery longer than this counts as a failure and is retried
 * @param maxBackoff the longest wait between retries
 * @param workers threads for deliveries: the bulkhead between subscribers and the rest of the service
 */
@Validated
@ConfigurationProperties("crm.outreach.events")
public record EventsProperties(
        @DefaultValue("true") boolean dispatchEnabled,
        @DefaultValue("50") @Min(1) @Max(500) int batchSize,
        @DefaultValue("10") @Min(1) @Max(50) int maxAttempts,
        @DefaultValue("60s") Duration lease,
        @DefaultValue("10s") Duration deliveryTimeout,
        @DefaultValue("5m") Duration maxBackoff,
        @DefaultValue("2") @Min(1) @Max(16) int workers) {
}

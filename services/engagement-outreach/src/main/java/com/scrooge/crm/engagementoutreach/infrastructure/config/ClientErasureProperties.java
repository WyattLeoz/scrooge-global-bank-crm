package com.scrooge.crm.engagementoutreach.infrastructure.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * {@code crm.outreach.client-erasure}: the queue of Client Management's {@code client.erased}
 * events. Bound only when {@code queueUrl} is set; without it the consumer does not run.
 *
 * @param queueUrl the SQS queue URL (env {@code CRM_CLIENT_ERASURE_QUEUE_URL})
 * @param batchSize messages received per poll (SQS allows 1 to 10)
 * @param waitSeconds long-poll wait per receive (SQS allows 0 to 20)
 * @param retryDelay pause after the queue could not be read, before polling again
 */
@Validated
@ConfigurationProperties("crm.outreach.client-erasure")
public record ClientErasureProperties(
        String queueUrl,
        @DefaultValue("5") @Min(1) @Max(10) int batchSize,
        @DefaultValue("20") @Min(0) @Max(20) int waitSeconds,
        @DefaultValue("5s") Duration retryDelay) {
}

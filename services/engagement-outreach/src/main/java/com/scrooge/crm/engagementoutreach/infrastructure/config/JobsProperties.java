package com.scrooge.crm.engagementoutreach.infrastructure.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * {@code crm.outreach.jobs}: the nightly evaluation.
 *
 * @param enabled run the scheduled triggers on this replica (tests turn them off and run the job by hand)
 * @param batchSize clients per batch transaction
 * @param statementTimeout per-statement limit inside a batch, so one slow query can't hold connections
 */
@Validated
@ConfigurationProperties("crm.outreach.jobs")
public record JobsProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("200") @Min(1) @Max(2000) int batchSize,
        @DefaultValue("30s") Duration statementTimeout) {
}

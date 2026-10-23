package com.scrooge.crm.engagementoutreach.domain.attempt;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * Limits on what an agent may log (spec §9), bound from {@code crm.outreach.logging}.
 *
 * @param maxBackdateDays how far in the past {@code occurredAt} may be
 * @param futureSkewMinutes how far in the future {@code occurredAt} may be (clock skew)
 * @param backdatedLimitSkipHours attempts older than this skip the limit rules and get only hard blocks
 * @param maxCallbackDays how far ahead a callback may be scheduled
 * @param rateLimitPerMinute attempts one agent may log per minute
 */
public record LoggingSettings(
        @Min(0) @Max(90) int maxBackdateDays,
        @Min(0) @Max(60) int futureSkewMinutes,
        @Min(1) @Max(720) int backdatedLimitSkipHours,
        @Min(1) @Max(90) int maxCallbackDays,
        @Min(1) @Max(600) int rateLimitPerMinute) {
}

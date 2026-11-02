package com.scrooge.crm.engagementoutreach.domain.rules;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * Contact-rule thresholds, bound from {@code crm.outreach.rules}. Every bound is checked at
 * startup, so a bad value stops the service instead of quietly changing who may be contacted.
 *
 * @param notInterestedCooldownDays days after NOT_INTERESTED during which outbound contact waits
 * @param rollingLimit outbound attempts allowed in any rolling window
 * @param rollingWindowDays length of that window
 * @param dailyLimit outbound attempts allowed per SGT day
 */
public record RuleSettings(
        @Min(0) @Max(365) int notInterestedCooldownDays,
        @Min(1) @Max(50) int rollingLimit,
        @Min(1) @Max(90) int rollingWindowDays,
        @Min(1) @Max(10) int dailyLimit) {
}

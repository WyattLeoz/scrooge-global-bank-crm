package com.scrooge.crm.engagementoutreach.domain.rules;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * Engagement and contact-rule thresholds (spec §6, §7), bound from {@code crm.outreach.rules}.
 * Every bound is checked at startup, so a bad value stops the service instead of quietly
 * changing who gets called (QA-M2).
 *
 * @param quietAfterMonths whole months without activity before ACTIVE becomes QUIET
 * @param dormantAfterMonths whole months without activity before QUIET becomes DORMANT
 * @param unreachableAfterFailures unanswered outbound phone calls, while dormant, before UNREACHABLE
 * @param notInterestedCooldownDays days after NOT_INTERESTED during which every campaign waits
 * @param rollingLimit outbound attempts allowed in any rolling window
 * @param rollingWindowDays length of that window
 * @param dailyLimit outbound attempts allowed per SGT day across different campaigns
 */
public record RuleSettings(
        @Min(1) @Max(24) int quietAfterMonths,
        @Min(2) @Max(60) int dormantAfterMonths,
        @Min(1) @Max(10) int unreachableAfterFailures,
        @Min(0) @Max(365) int notInterestedCooldownDays,
        @Min(1) @Max(50) int rollingLimit,
        @Min(1) @Max(90) int rollingWindowDays,
        @Min(1) @Max(10) int dailyLimit) {

    @AssertTrue(message = "dormant-after-months must be greater than quiet-after-months")
    public boolean isDormantAfterQuiet() {
        return dormantAfterMonths > quietAfterMonths;
    }
}

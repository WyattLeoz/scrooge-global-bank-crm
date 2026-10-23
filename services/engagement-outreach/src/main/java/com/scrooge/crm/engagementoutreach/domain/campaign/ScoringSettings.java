package com.scrooge.crm.engagementoutreach.domain.campaign;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Priority score weights (spec §8.3), bound from {@code crm.outreach.scoring}. Positive factors
 * must be at least 0 and negative ones at most 0, so a sign typo fails startup rather than
 * inverting a factor.
 *
 * @param base starting score before any factor applies
 * @param topReasons how many reasons each membership shows
 */
public record ScoringSettings(
        @Min(0) @Max(100) int base,
        @NotNull @Valid RecentInterest recentInterest,
        @NotNull @Valid PriorConversion priorConversion,
        @NotNull @Valid ProductFit productFit,
        @NotNull @Valid Responsiveness responsiveness,
        @NotNull @Valid Engagement engagement,
        @NotNull @Valid AtRisk atRisk,
        @NotNull @Valid CampaignFatigue campaignFatigue,
        @NotNull @Valid RecentContact recentContact,
        @NotNull @Valid Tiers tiers,
        @Min(1) @Max(10) int topReasons) {

    public PriorityTier tierFor(int score) {
        return PriorityTier.fromScore(score, tiers.highFrom(), tiers.mediumFrom());
    }

    /** RECENT_INTEREST: said INTERESTED in this campaign within {@code withinDays}. */
    public record RecentInterest(@Min(0) @Max(50) int points, @Min(1) @Max(365) int withinDays) {
    }

    /** PRIOR_CONVERSION: CONVERTED in another campaign within {@code withinMonths}. */
    public record PriorConversion(@Min(0) @Max(50) int points, @Min(1) @Max(60) int withinMonths) {
    }

    /** PRODUCT_FIT: points for each matching product-fit rule, up to {@code maxRules}. */
    public record ProductFit(@Min(0) @Max(50) int pointsEach, @Min(0) @Max(5) int maxRules) {
    }

    /**
     * RESPONSIVE / UNRESPONSIVE: judged on outbound phone calls in the last {@code lookbackMonths},
     * once there are at least {@code minAttempts}.
     */
    public record Responsiveness(
            @Min(1) @Max(20) int minAttempts,
            @Min(1) @Max(36) int lookbackMonths,
            @Min(0) @Max(100) int responsiveRatePercent,
            @Min(0) @Max(50) int responsivePoints,
            @Min(0) @Max(100) int unresponsiveRatePercent,
            @Min(-50) @Max(0) int unresponsivePoints) {

        @AssertTrue(message = "unresponsive-rate-percent must be below responsive-rate-percent")
        public boolean isRatesOrdered() {
            return unresponsiveRatePercent < responsiveRatePercent;
        }
    }

    /** ENGAGEMENT, SALES campaigns only: points by engagement state. */
    public record Engagement(
            @Min(0) @Max(50) int activePoints,
            @Min(-50) @Max(50) int quietPoints,
            @Min(-50) @Max(0) int dormantPoints) {
    }

    /** AT_RISK and AT_RISK_VALUE, LIFECYCLE campaigns only. */
    public record AtRisk(
            @Min(0) @Max(50) int quietPoints,
            @Min(0) @Max(50) int dormantPoints,
            @Min(0) @Max(50) int highValuePoints,
            @Min(0) int highValueDepositSgd) {
    }

    /** CAMPAIGN_FATIGUE: per outbound attempt already made in this campaign. */
    public record CampaignFatigue(@Min(-50) @Max(0) int pointsPerAttempt) {
    }

    /** RECENT_CONTACT: any outbound attempt within {@code withinDays}. */
    public record RecentContact(@Min(-50) @Max(0) int points, @Min(1) @Max(90) int withinDays) {
    }

    /** Lowest score of each tier; anything below {@code mediumFrom} is LOW. */
    public record Tiers(@Min(1) @Max(100) int highFrom, @Min(1) @Max(100) int mediumFrom) {

        @AssertTrue(message = "medium-from must be below high-from")
        public boolean isOrdered() {
            return mediumFrom < highFrom;
        }
    }
}

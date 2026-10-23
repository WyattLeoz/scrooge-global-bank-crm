package com.scrooge.crm.engagementoutreach.domain.stats;

import java.util.List;
import java.util.Map;

/**
 * A campaign's statistics (spec §14). Rates are fractions between 0 and 1, or null when there is
 * nothing to divide by: a missing number is never made up.
 *
 * @param scope ALL_AGENTS for admins, OWN_ATTEMPTS for an agent
 */
public record CampaignStats(
        String scope,
        long targeted,
        long eligibleNow,
        long contacted,
        long reached,
        Double contactRate,
        long conversions,
        Double conversionRate,
        Double avgAttemptsPerConversion,
        List<Group> byTier,
        List<Group> byAgent,
        List<Group> byChannel,
        List<Group> byAgeBand,
        Limits limits,
        Map<String, Long> ruleOverrides,
        Compliance compliance,
        Funnel funnel,
        Headline headline) {

    /** The same three numbers for one group of clients. */
    public record Group(String key, long contacted, long converted, Double conversionRate) {
    }

    public record Limits(long capped, long limited, long declined, long suppressed) {
    }

    /**
     * @param blockedClosedContacts outbound logs refused because the client was closed, counted by this
     *     replica since it started (a Micrometer counter); the dashboard sums replicas
     * @param outboundAfterClosure outbound attempts stored after a closure: must be 0
     */
    public record Compliance(long blockedClosedContacts, long outboundAfterClosure) {
    }

    public record Funnel(long targeted, long contacted, long reached, long interested, long converted) {
    }

    /**
     * "HIGH-priority clients converted at X% vs Y% for LOW (Z×)", computed from the data.
     * {@code text} and {@code ratio} are null when either tier has no contacts or LOW converted none.
     */
    public record Headline(Double highRate, Double lowRate, Double ratio, String text) {
    }
}

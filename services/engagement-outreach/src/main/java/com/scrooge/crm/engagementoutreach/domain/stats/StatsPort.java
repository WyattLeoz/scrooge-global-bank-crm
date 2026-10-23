package com.scrooge.crm.engagementoutreach.domain.stats;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Aggregates for campaign statistics (spec §14): plain SQL over {@code contact_attempt} and
 * {@code campaign_membership}, no pre-aggregation.
 *
 * <p>{@code agentId} null means all agents; otherwise memberships owned by and attempts made by
 * that agent. {@code from}/{@code to} bound attempts by {@code occurredAt} ([from, to)); either may
 * be null.
 */
public interface StatsPort {

    MembershipCounts memberships(UUID campaignId, String agentId);

    /** One row per client with at least one attempt in the campaign (within the period). */
    List<ClientOutcome> clientOutcomes(UUID campaignId, String agentId, Instant from, Instant to);

    /** Acknowledged soft violations, by rule code. */
    Map<String, Long> ruleOverrides(UUID campaignId, String agentId, Instant from, Instant to);

    /**
     * Outbound attempts stored while the client was closed (excluding the DO_NOT_CONTACT
     * attempt that created a closure). The compliance KPI: must always be 0.
     *
     * @param campaignId null for all attempts
     */
    long outboundAfterClosure(UUID campaignId);

    record MembershipCounts(long targeted, long eligibleNow, long capped, long limited, long declined,
            long suppressed) {
    }

    /**
     * What happened with one client in the campaign.
     *
     * @param firstTier priority tier at the client's first outbound attempt; null if not recorded
     * @param firstAgent / firstChannel of that first outbound attempt
     * @param attemptsToConvert outbound attempts up to and including the first conversion; 0 if none
     */
    record ClientOutcome(UUID clientId, LocalDate dateOfBirth, boolean contacted, boolean reached, boolean interested,
            boolean converted, String firstTier, String firstAgent, Channel firstChannel, int attemptsToConvert) {
    }
}

package com.scrooge.crm.engagementoutreach.domain.profile;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignMembership;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshot;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.client.DepositBand;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagement;
import com.scrooge.crm.engagementoutreach.domain.membership.NextAction;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One client's outreach profile (spec §10, {@code GET /clients/{id}}). Contact details come from
 * Client Management, not from here.
 *
 * @param campaigns memberships in ACTIVE campaigns, best first
 * @param nextBestAction null when nothing can be done (closed, unreachable, limited everywhere)
 */
public record ClientProfile(
        ClientProfileSnapshot client,
        int ageYears,
        String ageBand,
        long tenureMonths,
        DepositBand depositBand,
        ClientEngagement engagement,
        int unreachableAfter,
        Closure closure,
        List<ChannelStatus> channels,
        Limits limits,
        OpenCallback openCallback,
        List<CampaignStanding> campaigns,
        NextAction nextBestAction) {

    public record Closure(UUID closureId, ClosureReason reason, Instant closedAt) {
    }

    /** {@code reason} says why a channel is not allowed; null when it is. */
    public record ChannelStatus(Channel channel, boolean allowed, String reason) {
    }

    /**
     * The client-level contact limits right now.
     *
     * @param nextAllowedAt when outbound contact is next allowed, if a limit blocks it now and lifts on
     *     its own; null when contact is allowed now or blocked for good (closed, unreachable)
     */
    public record Limits(int outboundLastWindow, int rollingLimit, int rollingWindowDays, boolean contactedToday,
            Instant nextAllowedAt) {
    }

    public record OpenCallback(UUID callbackId, Instant dueAt, boolean overdue, UUID campaignId, String campaignName) {
    }

    public record CampaignStanding(Campaign campaign, CampaignMembership membership) {
    }
}

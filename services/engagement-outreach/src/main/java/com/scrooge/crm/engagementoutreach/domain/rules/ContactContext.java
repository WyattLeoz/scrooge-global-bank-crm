package com.scrooge.crm.engagementoutreach.domain.rules;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementResult;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Everything the contact rules need about one client, loaded once and shared by every
 * campaign evaluated for that client.
 *
 * @param engagement the client's derived engagement (state, cooldown)
 * @param openClosureAt when the client's open closure took effect; {@code null} if not closed
 * @param activeAndVerified Client Management lifecycle is ACTIVE and verification APPROVED
 * @param suppressedChannels channels with a suppression in force now
 * @param openCallbackDueAt due time of the client's OPEN callback; {@code null} if none
 * @param recentOutbound OUTBOUND attempts covering at least the rolling window and today (SGT)
 */
public record ContactContext(
        EngagementResult engagement,
        Instant openClosureAt,
        boolean activeAndVerified,
        Set<Channel> suppressedChannels,
        Instant openCallbackDueAt,
        List<OutboundAttempt> recentOutbound) {

    public ContactContext {
        Objects.requireNonNull(engagement, "engagement");
        suppressedChannels = Set.copyOf(suppressedChannels);
        recentOutbound = List.copyOf(recentOutbound);
    }

    /** An outbound attempt, as far as the limits care. {@code campaignId} is null for non-campaign contact. */
    public record OutboundAttempt(Instant occurredAt, UUID campaignId) {
        public OutboundAttempt {
            Objects.requireNonNull(occurredAt, "occurredAt");
        }
    }

    /**
     * The client's history in one campaign.
     *
     * @param outboundAttempts OUTBOUND attempts already made in this campaign
     * @param converted CONVERTED in this campaign
     * @param declined NOT_INTERESTED in this campaign
     * @param criteriaMet the campaign's criteria hold for this client (step 07)
     */
    public record CampaignFacts(
            UUID campaignId, int attemptCap, int outboundAttempts, boolean converted, boolean declined,
            boolean criteriaMet) {
        public CampaignFacts {
            Objects.requireNonNull(campaignId, "campaignId");
        }
    }
}

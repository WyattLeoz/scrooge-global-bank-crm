package com.scrooge.crm.engagementoutreach.domain.queue;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityReason;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityTier;
import com.scrooge.crm.engagementoutreach.domain.client.DepositBand;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import com.scrooge.crm.engagementoutreach.domain.membership.ActionKind;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One row of the Today queue or a campaign list (spec §10 "Queue item"): who to contact, for
 * which campaign, why, and on which channels.
 *
 * @param itemId {@code cb-<callbackId>} or {@code m-<campaignId>-<clientId>}
 * @param campaign null for a callback with no campaign
 * @param priority null for a callback with no campaign, or an unscored membership
 * @param membershipStatus null for a callback
 * @param dueAt the callback's due time; null for a membership
 * @param availableFrom when a LIMITED or CALLBACK_HELD client becomes callable
 */
public record QueueItem(
        String itemId,
        ActionKind kind,
        ClientRef client,
        CampaignRef campaign,
        String whyInQueue,
        Priority priority,
        MembershipStatus membershipStatus,
        int attemptsUsed,
        int attemptCap,
        Instant dueAt,
        boolean overdue,
        Instant availableFrom,
        List<Channel> allowedChannels,
        List<AlsoEligible> alsoEligibleFor,
        Instant lastAttemptAt) {

    public QueueItem {
        allowedChannels = List.copyOf(allowedChannels);
        alsoEligibleFor = List.copyOf(alsoEligibleFor);
    }

    public record ClientRef(UUID clientId, String displayName, String ageBand, EngagementState engagementState,
            DepositBand depositBand) {
    }

    public record CampaignRef(UUID campaignId, String name, CampaignKind kind) {
    }

    public record Priority(int score, PriorityTier tier, List<PriorityReason> reasons) {
    }

    /** Another campaign the client is ELIGIBLE for right now. */
    public record AlsoEligible(UUID campaignId, String name, Integer score) {
    }
}

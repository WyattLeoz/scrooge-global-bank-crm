package com.scrooge.crm.engagementoutreach.domain.membership;

import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignMembership;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityReason;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityTier;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Picks one action per client (spec §8.4), the same way for the client profile and the Today
 * queue: a callback due by the end of today first; otherwise the best ELIGIBLE membership,
 * SALES before LIFECYCLE (a sales call also re-engages the client), then higher score, then the
 * campaign ending soonest.
 */
public final class NextActionPicker {

    /** Best first. */
    public static final Comparator<Candidate> BEST_FIRST = Comparator
            .comparing((Candidate c) -> c.campaign().getKind() != CampaignKind.SALES)
            .thenComparing(c -> c.membership().getPriorityScore() == null ? 0 : c.membership().getPriorityScore(),
                    Comparator.reverseOrder())
            .thenComparing(c -> c.campaign().getEndDate() == null ? LocalDate.MAX : c.campaign().getEndDate())
            .thenComparing(c -> c.campaign().getCampaignId());

    private NextActionPicker() {
    }

    /**
     * @param callbackDueAt the client's OPEN callback, or null
     * @param endOfToday the start of tomorrow, SGT
     */
    public static Optional<NextAction> pick(Instant callbackDueAt, UUID callbackCampaignId, Instant now,
            Instant endOfToday, EngagementState state, List<Candidate> memberships) {
        if (callbackDueAt != null && callbackDueAt.isBefore(endOfToday)) {
            String why = callbackDueAt.isBefore(now) ? "Callback overdue" : "Callback due today";
            return Optional.of(new NextAction(ActionKind.CALLBACK, callbackCampaignId, why));
        }
        return memberships.stream()
                .filter(c -> c.membership().getStatus() == MembershipStatus.ELIGIBLE)
                .min(BEST_FIRST)
                .map(best -> new NextAction(kind(best, state), best.campaign().getCampaignId(), why(best)));
    }

    public static ActionKind kind(Candidate candidate, EngagementState state) {
        if (candidate.campaign().getKind() == CampaignKind.SALES) {
            return ActionKind.CAMPAIGN_CALL;
        }
        return state == EngagementState.DORMANT ? ActionKind.REACTIVATION : ActionKind.CHECK_IN;
    }

    /** SALES: "campaign · tier priority". LIFECYCLE: its largest reason, e.g. "Dormant for 14 months". */
    public static String why(Candidate candidate) {
        CampaignMembership membership = candidate.membership();
        if (candidate.campaign().getKind() == CampaignKind.SALES) {
            return candidate.campaign().getName() + " · " + tierLabel(membership.getPriorityTier());
        }
        return membership.getReasons().stream().findFirst().map(PriorityReason::text)
                .orElse(candidate.campaign().getName());
    }

    private static String tierLabel(PriorityTier tier) {
        return tier == null ? "Unscored" : switch (tier) {
            case HIGH -> "High priority";
            case MEDIUM -> "Medium priority";
            case LOW -> "Low priority";
        };
    }

    /** A membership with its campaign. */
    public record Candidate(Campaign campaign, CampaignMembership membership) {
    }
}

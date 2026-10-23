package com.scrooge.crm.engagementoutreach.domain.campaign.scoring;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.campaign.ScoringSettings;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ClientAttributes;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ProductFitRule;
import com.scrooge.crm.engagementoutreach.domain.client.DepositBand;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Spec §8.3 weights, campaigns and builders shared by the scoring tests. "Now" is 13 Oct 2026, 10:00 SGT. */
public final class ScoringFixtures {

    public static final ZoneId SGT = ZoneId.of("Asia/Singapore");
    public static final Instant NOW = sgt("2026-10-13T10:00");
    public static final BusinessCalendar CALENDAR = new BusinessCalendar(Clock.systemUTC(), SGT);

    /** The values shipped in application.yml. */
    public static final ScoringSettings WEIGHTS = new ScoringSettings(40,
            new ScoringSettings.RecentInterest(25, 30),
            new ScoringSettings.PriorConversion(15, 24),
            new ScoringSettings.ProductFit(10, 2),
            new ScoringSettings.Responsiveness(3, 12, 50, 10, 25, -10),
            new ScoringSettings.Engagement(5, 0, -5),
            new ScoringSettings.AtRisk(10, 20, 10, 50_000),
            new ScoringSettings.CampaignFatigue(-8),
            new ScoringSettings.RecentContact(-10, 7),
            new ScoringSettings.Tiers(70, 45),
            3);

    public static final UUID FD_PROMO = UUID.fromString("c0000000-0000-4000-8000-000000000001");
    public static final UUID REACTIVATION = UUID.fromString("c0000000-0000-4000-8000-000000000003");
    public static final UUID SAVINGS_BOOSTER = UUID.fromString("c0000000-0000-4000-8000-000000000004");

    private ScoringFixtures() {
    }

    public static Instant sgt(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(SGT).toInstant();
    }

    public static ScoringInput.Campaign sales(UUID id, List<ProductFitRule> productFit) {
        return new ScoringInput.Campaign(id, CampaignKind.SALES, Product.FIXED_DEPOSIT, productFit);
    }

    public static ScoringInput.Campaign lifecycle(UUID id) {
        return new ScoringInput.Campaign(id, CampaignKind.LIFECYCLE, null, List.of());
    }

    public static ClientAttributes attributes(EngagementState state, int monthsSinceLastContact) {
        return new ClientAttributes(40, 60, state, Set.of("Savings"), 1, DepositBand.SGD_10K_50K,
                monthsSinceLastContact, Set.of());
    }

    public static ScoringInput.PastAttempt call(String sgtDateTime, UUID campaignId, String campaignName, Outcome outcome) {
        return new ScoringInput.PastAttempt(campaignId, campaignName, Direction.OUTBOUND, Channel.PHONE, outcome,
                sgt(sgtDateTime));
    }

    public static ScoringInput.PastAttempt attempt(Instant at, UUID campaignId, Direction direction, Channel channel,
            Outcome outcome) {
        return new ScoringInput.PastAttempt(campaignId, campaignId == null ? null : "Campaign", direction, channel,
                outcome, at);
    }

    public static ScoringInput input(ScoringInput.Campaign campaign, ClientAttributes client, String deposit,
            List<ScoringInput.PastAttempt> attempts) {
        return new ScoringInput(campaign, client, new BigDecimal(deposit), attempts, NOW, WEIGHTS, CALENDAR);
    }

    /** A plain SALES campaign and an ACTIVE client with no history, plus the given attempts. */
    public static ScoringInput withAttempts(List<ScoringInput.PastAttempt> attempts) {
        return input(sales(FD_PROMO, List.of()), attributes(EngagementState.ACTIVE, 0), "20000", attempts);
    }
}

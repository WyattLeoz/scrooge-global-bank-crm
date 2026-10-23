package com.scrooge.crm.engagementoutreach.domain.campaign.scoring;

import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.FD_PROMO;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.REACTIVATION;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.SAVINGS_BOOSTER;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.call;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.input;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.lifecycle;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.sales;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityReason;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityTier;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ClientAttributes;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaParser;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ProductFitRule;
import com.scrooge.crm.engagementoutreach.domain.client.DepositBand;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The worked examples of spec §8.3, exactly. These numbers are the demo; they must not drift. */
class WorkedExamplesTest {

    private static final PriorityScorer SCORER = new PriorityScorer(PriorityScorer.standardFactors());
    private static final String SAVINGS_BOOSTER_NAME = "Savings Booster Q1";

    /** The FD promo's product fit from spec §8.2, in the criteria language. */
    private static final List<ProductFitRule> FD_FIT = CriteriaParser.parseProductFit(JsonMapper.builder().build()
            .readTree("""
                    [{"label":"Opened with SGD 50,000+","condition":{"field":"depositBand","op":"gte","value":"SGD_50K_PLUS"}},
                     {"label":"Client for 3+ years","condition":{"field":"tenureMonths","op":"gte","value":36}}]"""));

    /**
     * Tan Wei Ling's last 12 months: six outbound calls, four answered, the last reach being her
     * Savings Booster conversion on 11 Feb (eight months ago, so she is QUIET).
     */
    private static final List<ScoringInput.PastAttempt> TAN_HISTORY = List.of(
            call("2025-11-03T11:00", null, null, Outcome.NO_ANSWER),
            call("2025-11-20T15:00", null, null, Outcome.CONNECTED),
            call("2025-12-05T10:30", null, null, Outcome.NO_ANSWER),
            call("2026-01-15T14:00", SAVINGS_BOOSTER, SAVINGS_BOOSTER_NAME, Outcome.INTERESTED),
            call("2026-02-02T16:00", null, null, Outcome.CONNECTED),
            call("2026-02-11T11:20", SAVINGS_BOOSTER, SAVINGS_BOOSTER_NAME, Outcome.CONVERTED));

    private static ClientAttributes tan(EngagementState state, int monthsSinceLastContact) {
        return new ClientAttributes(38, 116, state, Set.of("Savings"), 1, DepositBand.SGD_50K_PLUS,
                monthsSinceLastContact, Set.of(Product.SAVINGS_ACCOUNT));
    }

    @Test
    void tanWeiLingOnTheFixedDepositIs85High() {
        PriorityScore score = SCORER.score(input(sales(FD_PROMO, FD_FIT), tan(EngagementState.QUIET, 8), "62000",
                TAN_HISTORY));

        // 40 base + 15 prior conversion + 10 + 10 product fit + 10 responsive + 0 quiet
        assertThat(score.score()).isEqualTo(85);
        assertThat(score.tier()).isEqualTo(PriorityTier.HIGH);
        // RESPONSIVE also has 10 points; table order puts product fit first.
        assertThat(score.reasons()).containsExactly(
                new PriorityReason("PRIOR_CONVERSION", "Converted in Savings Booster Q1", 15),
                new PriorityReason("PRODUCT_FIT", "Opened with SGD 50,000+", 10),
                new PriorityReason("PRODUCT_FIT", "Client for 3+ years", 10));
    }

    @Test
    void afterSayingInterestedTodayTanIs97() {
        List<ScoringInput.PastAttempt> history = new ArrayList<>(TAN_HISTORY);
        history.add(call("2026-10-13T09:30", FD_PROMO, "12-month Fixed Deposit Promo", Outcome.INTERESTED));

        PriorityScore score = SCORER.score(input(sales(FD_PROMO, FD_FIT), tan(EngagementState.ACTIVE, 0), "62000",
                history));

        // 85 + 25 interest + 5 now active - 8 one attempt in this campaign - 10 contacted today
        assertThat(score.score()).isEqualTo(97);
        assertThat(score.tier()).isEqualTo(PriorityTier.HIGH);
        assertThat(score.reasons()).containsExactly(
                new PriorityReason("RECENT_INTEREST", "Said Interested on 13 Oct", 25),
                new PriorityReason("PRIOR_CONVERSION", "Converted in Savings Booster Q1", 15),
                new PriorityReason("PRODUCT_FIT", "Opened with SGD 50,000+", 10));
    }

    @Test
    void rajeshKumarOnReactivationIs44LowButStillListed() {
        ClientAttributes rajesh = new ClientAttributes(52, 200, EngagementState.DORMANT, Set.of("Savings", "Checking"),
                2, DepositBand.SGD_10K_50K, 14, Set.of());
        List<ScoringInput.PastAttempt> history = List.of(
                call("2026-09-10T10:00", REACTIVATION, "Relationship Reactivation", Outcome.NO_ANSWER),
                call("2026-09-24T16:30", REACTIVATION, "Relationship Reactivation", Outcome.NO_ANSWER));

        PriorityScore score = SCORER.score(input(lifecycle(REACTIVATION), rajesh, "30000", history));

        // 40 base + 20 dormant - 16 for two attempts
        assertThat(score.score()).isEqualTo(44);
        assertThat(score.tier()).isEqualTo(PriorityTier.LOW);
        assertThat(score.reasons()).containsExactly(
                new PriorityReason("AT_RISK", "Dormant for 14 months", 20),
                new PriorityReason("CAMPAIGN_FATIGUE", "Already tried 2 times in this campaign", -16));
    }
}

package com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors;

import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.FD_PROMO;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.NOW;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.REACTIVATION;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.SAVINGS_BOOSTER;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.attempt;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.attributes;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.call;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.input;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.lifecycle;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.sales;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.sgt;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.withAttempts;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.Condition;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaField;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.Operator;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ProductFitRule;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.Contribution;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Each factor of spec §8.3, on and off at its threshold. */
class ScoringFactorsTest {

    private static final UUID OTHER = UUID.fromString("c0000000-0000-4000-8000-000000000099");

    @Nested
    class RecentInterest {

        private final RecentInterestFactor factor = new RecentInterestFactor();

        private List<Contribution> interestedAt(Instant at, UUID campaign) {
            return factor.apply(withAttempts(List.of(attempt(at, campaign, Direction.OUTBOUND, Channel.PHONE,
                    Outcome.INTERESTED))));
        }

        @Test
        void exactlyThirtyDaysAgoCounts() {
            assertThat(interestedAt(NOW.minus(Duration.ofDays(30)), FD_PROMO))
                    .containsExactly(new Contribution("RECENT_INTEREST", "Said Interested on 13 Sep", 25));
        }

        @Test
        void aMomentEarlierDoesNot() {
            assertThat(interestedAt(NOW.minus(Duration.ofDays(30)).minusSeconds(1), FD_PROMO)).isEmpty();
        }

        @Test
        void interestInAnotherCampaignDoesNotCount() {
            assertThat(interestedAt(NOW.minus(Duration.ofDays(2)), OTHER)).isEmpty();
        }

        @Test
        void theLatestInterestIsNamed() {
            List<Contribution> contributions = factor.apply(withAttempts(List.of(
                    call("2026-10-01T10:00", FD_PROMO, "FD", Outcome.INTERESTED),
                    call("2026-10-08T10:00", FD_PROMO, "FD", Outcome.INTERESTED))));

            assertThat(contributions).extracting(Contribution::text).containsExactly("Said Interested on 8 Oct");
        }
    }

    @Nested
    class PriorConversion {

        private final PriorConversionFactor factor = new PriorConversionFactor();

        @Test
        void twentyThreeMonthsAgoInAnotherCampaignCounts() {
            assertThat(factor.apply(withAttempts(List.of(call("2024-11-13T10:00", SAVINGS_BOOSTER, "Savings Booster Q4",
                    Outcome.CONVERTED))))).containsExactly(
                    new Contribution("PRIOR_CONVERSION", "Converted in Savings Booster Q4", 15));
        }

        @Test
        void twentyFourMonthsAgoDoesNot() {
            assertThat(factor.apply(withAttempts(List.of(call("2024-10-13T10:00", SAVINGS_BOOSTER, "Old",
                    Outcome.CONVERTED))))).isEmpty();
        }

        @Test
        void aConversionInThisCampaignOrWithoutOneDoesNotCount() {
            assertThat(factor.apply(withAttempts(List.of(
                    call("2026-09-01T10:00", FD_PROMO, "FD", Outcome.CONVERTED),
                    call("2026-09-02T10:00", null, null, Outcome.CONVERTED),
                    call("2026-09-03T10:00", SAVINGS_BOOSTER, "SB", Outcome.INTERESTED))))).isEmpty();
        }

        @Test
        void theLatestConversionIsNamed() {
            assertThat(factor.apply(withAttempts(List.of(
                    call("2025-06-01T10:00", SAVINGS_BOOSTER, "Older", Outcome.CONVERTED),
                    call("2026-02-11T10:00", OTHER, "Newer", Outcome.CONVERTED)))))
                    .extracting(Contribution::text).containsExactly("Converted in Newer");
        }
    }

    @Nested
    class ProductFit {

        private static ProductFitRule rule(String label, int minAge) {
            return new ProductFitRule(label, new Condition.Range(CriteriaField.AGE_YEARS, Operator.GTE, minAge,
                    Integer.MAX_VALUE));
        }

        @Test
        void eachMatchingRuleCountsUpToTheMaximum() {
            // The client is 40: the first, third and fourth rules match; only two count.
            ScoringInput input = input(sales(FD_PROMO, List.of(rule("Over 30", 30), rule("Over 50", 50),
                    rule("Over 35", 35), rule("Over 18", 18))), attributes(EngagementState.ACTIVE, 0), "1000", List.of());

            assertThat(new ProductFitFactor().apply(input)).containsExactly(
                    new Contribution("PRODUCT_FIT", "Over 30", 10),
                    new Contribution("PRODUCT_FIT", "Over 35", 10));
        }
    }

    @Nested
    class Responsiveness {

        private final ResponsivenessFactor factor = new ResponsivenessFactor();

        /** {@code answered} reached calls and {@code missed} unanswered ones, all recent outbound phone calls. */
        private List<Contribution> calls(int answered, int missed) {
            var attempts = new java.util.ArrayList<ScoringInput.PastAttempt>();
            for (int i = 0; i < answered; i++) {
                attempts.add(attempt(NOW.minus(Duration.ofDays(10 + i)), null, Direction.OUTBOUND, Channel.PHONE,
                        Outcome.CONNECTED));
            }
            for (int i = 0; i < missed; i++) {
                attempts.add(attempt(NOW.minus(Duration.ofDays(40 + i)), null, Direction.OUTBOUND, Channel.PHONE,
                        Outcome.NO_ANSWER));
            }
            return factor.apply(withAttempts(attempts));
        }

        @ParameterizedTest(name = "{0} of {1} answered -> {2}")
        @CsvSource(nullValues = "-", value = {
                "2, 0, -",             // two calls: not enough to judge
                "2, 1, RESPONSIVE",    // 67%
                "2, 2, RESPONSIVE",    // exactly 50%
                "2, 3, -",             // 40%: in between
                "1, 3, -",             // exactly 25%: not below
                "1, 4, UNRESPONSIVE",  // 20%
                "0, 3, UNRESPONSIVE",
        })
        void reachRateDecides(int answered, int missed, String expected) {
            assertThat(calls(answered, missed)).extracting(Contribution::code)
                    .containsExactlyElementsOf(expected == null ? List.of() : List.of(expected));
        }

        @Test
        void textsCountTheCalls() {
            assertThat(calls(4, 2)).containsExactly(new Contribution("RESPONSIVE", "Answered 4 of 6 recent calls", 10));
            assertThat(calls(1, 4)).containsExactly(new Contribution("UNRESPONSIVE", "Answered 1 of 5 recent calls", -10));
        }

        @Test
        void onlyRecentOutboundPhoneCallsCount() {
            List<Contribution> contributions = factor.apply(withAttempts(List.of(
                    attempt(NOW.minus(Duration.ofDays(5)), null, Direction.OUTBOUND, Channel.SMS, Outcome.NO_ANSWER),
                    attempt(NOW.minus(Duration.ofDays(6)), null, Direction.INBOUND, Channel.PHONE, Outcome.CONNECTED),
                    attempt(sgt("2025-10-13T09:00"), null, Direction.OUTBOUND, Channel.PHONE, Outcome.NO_ANSWER),
                    attempt(NOW.minus(Duration.ofDays(7)), null, Direction.OUTBOUND, Channel.PHONE, Outcome.NO_ANSWER),
                    attempt(NOW.minus(Duration.ofDays(8)), null, Direction.OUTBOUND, Channel.PHONE, Outcome.NO_ANSWER))));

            // Only the last two qualify (the 2025 call is exactly 12 months old): not enough to judge.
            assertThat(contributions).isEmpty();
        }
    }

    @Nested
    class Engagement {

        private final EngagementFactor factor = new EngagementFactor();

        @ParameterizedTest(name = "{0} -> {1}")
        @CsvSource(nullValues = "-", value = {
                "ACTIVE,      5, Active relationship",
                "QUIET,       0, Quiet for 9 months",
                "DORMANT,    -5, Dormant for 9 months",
                "UNREACHABLE, -, -",
                "CLOSED,      -, -",
        })
        void salesCampaignsWeighTheRelationship(EngagementState state, Integer points, String text) {
            List<Contribution> contributions = factor.apply(input(sales(FD_PROMO, List.of()), attributes(state, 9),
                    "1000", List.of()));

            assertThat(contributions).containsExactlyElementsOf(
                    points == null ? List.of() : List.of(new Contribution("ENGAGEMENT", text, points)));
        }

        @Test
        void lifecycleCampaignsUseAtRiskInstead() {
            assertThat(factor.apply(input(lifecycle(REACTIVATION), attributes(EngagementState.ACTIVE, 0), "1000",
                    List.of()))).isEmpty();
        }
    }

    @Nested
    class AtRisk {

        private final AtRiskFactor factor = new AtRiskFactor();

        @ParameterizedTest(name = "{0} -> {1}")
        @CsvSource(nullValues = "-", value = {
                "QUIET,       10, Quiet for 14 months",
                "DORMANT,     20, Dormant for 14 months",
                "ACTIVE,      -,  -",
                "UNREACHABLE, -,  -",
                "CLOSED,      -,  -",
        })
        void lifecycleCampaignsWeighTheSilence(EngagementState state, Integer points, String text) {
            List<Contribution> contributions = factor.apply(input(lifecycle(REACTIVATION), attributes(state, 14),
                    "1000", List.of()));

            assertThat(contributions).containsExactlyElementsOf(
                    points == null ? List.of() : List.of(new Contribution("AT_RISK", text, points)));
        }

        @Test
        void salesCampaignsUseEngagementInstead() {
            assertThat(factor.apply(input(sales(FD_PROMO, List.of()), attributes(EngagementState.DORMANT, 14), "1000",
                    List.of()))).isEmpty();
        }
    }

    @Nested
    class AtRiskValue {

        private final AtRiskValueFactor factor = new AtRiskValueFactor();

        @ParameterizedTest(name = "{0}, SGD {1} -> {2}")
        @CsvSource({
                "DORMANT, 50000,    true",
                "QUIET,   80000,    true",
                "DORMANT, 49999.99, false",
                "ACTIVE,  80000,    false",
        })
        void highValueClientsDriftingAway(EngagementState state, String deposit, boolean applies) {
            List<Contribution> contributions = factor.apply(input(lifecycle(REACTIVATION), attributes(state, 14),
                    deposit, List.of()));

            assertThat(contributions).containsExactlyElementsOf(applies
                    ? List.of(new Contribution("AT_RISK_VALUE", "High-value client drifting away", 10))
                    : List.of());
        }

        @Test
        void onlyForLifecycleCampaigns() {
            assertThat(factor.apply(input(sales(FD_PROMO, List.of()), attributes(EngagementState.DORMANT, 14), "80000",
                    List.of()))).isEmpty();
        }
    }

    @Nested
    class CampaignFatigue {

        private final CampaignFatigueFactor factor = new CampaignFatigueFactor();

        @Test
        void noAttemptsNoPenalty() {
            assertThat(factor.apply(withAttempts(List.of(call("2026-10-01T10:00", OTHER, "Other", Outcome.NO_ANSWER)))))
                    .isEmpty();
        }

        @Test
        void eightPointsPerOutboundAttemptInThisCampaign() {
            assertThat(factor.apply(withAttempts(List.of(
                    call("2026-10-01T10:00", FD_PROMO, "FD", Outcome.NO_ANSWER),
                    attempt(NOW.minus(Duration.ofDays(3)), FD_PROMO, Direction.INBOUND, Channel.BRANCH,
                            Outcome.CONNECTED)))))
                    .containsExactly(new Contribution("CAMPAIGN_FATIGUE", "Already tried 1 time in this campaign", -8));
        }
    }

    @Nested
    class RecentContact {

        private final RecentContactFactor factor = new RecentContactFactor();

        private List<Contribution> outboundAt(Instant at) {
            return factor.apply(withAttempts(List.of(attempt(at, OTHER, Direction.OUTBOUND, Channel.EMAIL,
                    Outcome.NO_ANSWER))));
        }

        @ParameterizedTest(name = "{0} -> {1}")
        @CsvSource({
                "2026-10-13T08:00, Contacted today",
                "2026-10-12T23:30, Contacted yesterday",
                "2026-10-10T10:00, Contacted 3 days ago",
                "2026-10-06T10:00, Contacted 7 days ago",  // exactly seven days
        })
        void anyOutboundContactThisWeek(String sgtDateTime, String text) {
            assertThat(outboundAt(sgt(sgtDateTime))).containsExactly(new Contribution("RECENT_CONTACT", text, -10));
        }

        @Test
        void aMomentOverSevenDaysDoesNotCount() {
            assertThat(outboundAt(NOW.minus(Duration.ofDays(7)).minusSeconds(1))).isEmpty();
        }

        @Test
        void inboundContactIsNotPenalised() {
            assertThat(factor.apply(withAttempts(List.of(attempt(NOW.minus(Duration.ofHours(1)), null,
                    Direction.INBOUND, Channel.BRANCH, Outcome.CONNECTED))))).isEmpty();
        }

        @Test
        void aContactLoggedSlightlyAheadOfNowCountsAsToday() {
            // Up to 5 minutes of future skew is accepted at log time.
            assertThat(outboundAt(NOW.plus(Duration.ofMinutes(3)))).extracting(Contribution::text)
                    .containsExactly("Contacted today");
        }
    }
}

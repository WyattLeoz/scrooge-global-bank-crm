package com.scrooge.crm.engagementoutreach.domain.campaign.scoring;

import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.WEIGHTS;
import static com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFixtures.withAttempts;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityReason;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityTier;
import com.scrooge.crm.engagementoutreach.domain.campaign.ScoringSettings;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The scorer itself: sum, clamp, tier and reason selection, with stand-in factors. */
class PriorityScorerTest {

    /** A factor that always contributes the given points. */
    private static ScoringFactor fixed(String code, int points) {
        return input -> List.of(new Contribution(code, code.toLowerCase(), points));
    }

    private static PriorityScore score(ScoringFactor... factors) {
        return new PriorityScorer(List.of(factors)).score(withAttempts(List.of()));
    }

    @Test
    void baseAloneIsLow() {
        PriorityScore score = score();

        assertThat(score.score()).isEqualTo(40);
        assertThat(score.tier()).isEqualTo(PriorityTier.LOW);
        assertThat(score.reasons()).isEmpty();
    }

    @Test
    void clampsAtOneHundred() {
        assertThat(score(fixed("HUGE", 200)).score()).isEqualTo(100);
    }

    @Test
    void clampsAtZero() {
        PriorityScore score = score(fixed("AWFUL", -200));

        assertThat(score.score()).isZero();
        assertThat(score.tier()).isEqualTo(PriorityTier.LOW);
        // The reason still shows the real contribution, not the clamped one.
        assertThat(score.reasons()).containsExactly(new PriorityReason("AWFUL", "awful", -200));
    }

    @Test
    void tierBoundariesComeFromTheSettings() {
        assertThat(score(fixed("A", 30)).tier()).isEqualTo(PriorityTier.HIGH);   // 70
        assertThat(score(fixed("A", 29)).tier()).isEqualTo(PriorityTier.MEDIUM); // 69
        assertThat(score(fixed("A", 5)).tier()).isEqualTo(PriorityTier.MEDIUM);  // 45
        assertThat(score(fixed("A", 4)).tier()).isEqualTo(PriorityTier.LOW);     // 44
    }

    @Test
    void reasonsAreTheThreeLargestByAbsolutePoints() {
        PriorityScore score = score(fixed("SMALL", 3), fixed("PENALTY", -20), fixed("BONUS", 15), fixed("MID", 8));

        assertThat(score.reasons()).extracting(PriorityReason::code).containsExactly("PENALTY", "BONUS", "MID");
        assertThat(score.score()).isEqualTo(46);
    }

    @Test
    void equalReasonsKeepTheFactorOrder() {
        PriorityScore score = score(fixed("FIRST", 10), fixed("SECOND", -10), fixed("THIRD", 10), fixed("FOURTH", 10));

        assertThat(score.reasons()).extracting(PriorityReason::code).containsExactly("FIRST", "SECOND", "THIRD");
    }

    @Test
    void zeroPointContributionsAreNotReasons() {
        assertThat(score(fixed("NOTHING", 0), fixed("SOMETHING", 5)).reasons())
                .extracting(PriorityReason::code).containsExactly("SOMETHING");
    }

    @Test
    void reasonCountComesFromTheSettings() {
        ScoringSettings one = new ScoringSettings(40, WEIGHTS.recentInterest(), WEIGHTS.priorConversion(),
                WEIGHTS.productFit(), WEIGHTS.responsiveness(), WEIGHTS.engagement(), WEIGHTS.atRisk(),
                WEIGHTS.campaignFatigue(), WEIGHTS.recentContact(), WEIGHTS.tiers(), 1);
        ScoringInput base = withAttempts(List.of());
        ScoringInput input = new ScoringInput(base.campaign(), base.client(), base.totalInitialDeposit(),
                base.attempts(), base.now(), one, base.calendar());

        PriorityScore score = new PriorityScorer(List.of(fixed("A", 5), fixed("B", 9))).score(input);

        assertThat(score.reasons()).extracting(PriorityReason::code).containsExactly("B");
    }

    @Test
    void aNewFactorIsOneClassAndOneRegistration() {
        // QA-M1: nothing else changes to add a factor.
        List<ScoringFactor> factors = new ArrayList<>(PriorityScorer.standardFactors());
        factors.add(new BirthdayMonthFactor());

        PriorityScore score = new PriorityScorer(factors).score(withAttempts(List.of()));

        // Base 40 + 5 ACTIVE (from the standard engagement factor) + 7 from the new one.
        assertThat(score.score()).isEqualTo(52);
        assertThat(score.reasons()).extracting(PriorityReason::code).contains("BIRTHDAY_MONTH");
    }

    /** A dummy extra factor, as a team member would add one. */
    private static final class BirthdayMonthFactor implements ScoringFactor {
        @Override
        public List<Contribution> apply(ScoringInput input) {
            return List.of(new Contribution("BIRTHDAY_MONTH", "Birthday this month", 7));
        }
    }
}

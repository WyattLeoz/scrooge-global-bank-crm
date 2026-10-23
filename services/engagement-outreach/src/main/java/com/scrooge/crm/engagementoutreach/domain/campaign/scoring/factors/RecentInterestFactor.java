package com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors;

import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.Contribution;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/** RECENT_INTEREST: said INTERESTED in this campaign within the last {@code withinDays}. */
public final class RecentInterestFactor implements ScoringFactor {

    @Override
    public List<Contribution> apply(ScoringInput input) {
        var weights = input.weights().recentInterest();
        Instant since = input.now().minus(Duration.ofDays(weights.withinDays()));
        return input.inThisCampaign()
                .filter(attempt -> attempt.outcome() == Outcome.INTERESTED && !attempt.occurredAt().isBefore(since))
                .map(ScoringInput.PastAttempt::occurredAt)
                .max(Comparator.naturalOrder())
                .map(at -> List.of(new Contribution("RECENT_INTEREST", "Said Interested on " + Texts.day(input, at),
                        weights.points())))
                .orElse(List.of());
    }
}

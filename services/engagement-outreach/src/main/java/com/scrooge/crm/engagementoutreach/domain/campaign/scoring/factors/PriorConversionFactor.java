package com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors;

import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.Contribution;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import java.util.Comparator;
import java.util.List;

/** PRIOR_CONVERSION: CONVERTED in another campaign within the last {@code withinMonths} (whole SGT months). */
public final class PriorConversionFactor implements ScoringFactor {

    @Override
    public List<Contribution> apply(ScoringInput input) {
        var weights = input.weights().priorConversion();
        return input.attempts().stream()
                .filter(attempt -> attempt.outcome() == Outcome.CONVERTED
                        && attempt.campaignId() != null
                        && !attempt.campaignId().equals(input.campaign().campaignId())
                        && input.monthsAgo(attempt.occurredAt()) < weights.withinMonths())
                .max(Comparator.comparing(ScoringInput.PastAttempt::occurredAt))
                .map(latest -> List.of(new Contribution("PRIOR_CONVERSION", "Converted in " + latest.campaignName(),
                        weights.points())))
                .orElse(List.of());
    }
}

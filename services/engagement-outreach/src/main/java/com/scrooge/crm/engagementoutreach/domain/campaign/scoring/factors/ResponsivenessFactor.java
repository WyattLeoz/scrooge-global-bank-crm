package com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors;

import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.Contribution;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;
import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import java.util.List;

/**
 * RESPONSIVE / UNRESPONSIVE: the reach rate of outbound phone calls in the last
 * {@code lookbackMonths}, once there are at least {@code minAttempts}. In between the two
 * thresholds, nothing.
 */
public final class ResponsivenessFactor implements ScoringFactor {

    @Override
    public List<Contribution> apply(ScoringInput input) {
        var weights = input.weights().responsiveness();
        List<Boolean> reached = input.attempts().stream()
                .filter(attempt -> attempt.direction() == Direction.OUTBOUND && attempt.channel() == Channel.PHONE
                        && input.monthsAgo(attempt.occurredAt()) < weights.lookbackMonths())
                .map(attempt -> attempt.outcome().isReached())
                .toList();
        int calls = reached.size();
        if (calls < weights.minAttempts()) {
            return List.of();
        }
        int answered = (int) reached.stream().filter(Boolean::booleanValue).count();
        String text = "Answered " + answered + " of " + calls + " recent calls";
        // Compare in whole numbers: answered / calls >= rate% without rounding.
        if (answered * 100 >= weights.responsiveRatePercent() * calls) {
            return List.of(new Contribution("RESPONSIVE", text, weights.responsivePoints()));
        }
        if (answered * 100 < weights.unresponsiveRatePercent() * calls) {
            return List.of(new Contribution("UNRESPONSIVE", text, weights.unresponsivePoints()));
        }
        return List.of();
    }
}

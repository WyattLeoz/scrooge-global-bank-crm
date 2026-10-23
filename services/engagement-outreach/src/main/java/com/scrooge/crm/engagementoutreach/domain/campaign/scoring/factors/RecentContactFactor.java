package com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors;

import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.Contribution;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;

/** RECENT_CONTACT: any outbound attempt, in any campaign, within the last {@code withinDays}. */
public final class RecentContactFactor implements ScoringFactor {

    @Override
    public List<Contribution> apply(ScoringInput input) {
        var weights = input.weights().recentContact();
        Instant since = input.now().minus(Duration.ofDays(weights.withinDays()));
        return input.attempts().stream()
                .filter(attempt -> attempt.direction() == Direction.OUTBOUND && !attempt.occurredAt().isBefore(since))
                .map(ScoringInput.PastAttempt::occurredAt)
                .max(Comparator.naturalOrder())
                .map(latest -> List.of(new Contribution("RECENT_CONTACT", text(input, latest), weights.points())))
                .orElse(List.of());
    }

    private static String text(ScoringInput input, Instant latest) {
        long days = ChronoUnit.DAYS.between(input.calendar().dateOf(latest), input.calendar().dateOf(input.now()));
        if (days <= 0) {
            return "Contacted today";
        }
        return days == 1 ? "Contacted yesterday" : "Contacted " + days + " days ago";
    }
}

package com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors;

import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.Contribution;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import java.util.List;

/** ENGAGEMENT, SALES campaigns only: an active relationship is a better moment to sell than a fading one. */
public final class EngagementFactor implements ScoringFactor {

    @Override
    public List<Contribution> apply(ScoringInput input) {
        if (input.campaign().kind() != CampaignKind.SALES) {
            return List.of();
        }
        var weights = input.weights().engagement();
        long months = input.client().monthsSinceLastContact();
        return switch (input.client().engagementState()) {
            case ACTIVE -> List.of(new Contribution("ENGAGEMENT", "Active relationship", weights.activePoints()));
            case QUIET -> List.of(new Contribution("ENGAGEMENT", "Quiet for " + months + " months", weights.quietPoints()));
            case DORMANT -> List.of(new Contribution("ENGAGEMENT", "Dormant for " + months + " months",
                    weights.dormantPoints()));
            case UNREACHABLE, CLOSED -> List.of();
        };
    }
}

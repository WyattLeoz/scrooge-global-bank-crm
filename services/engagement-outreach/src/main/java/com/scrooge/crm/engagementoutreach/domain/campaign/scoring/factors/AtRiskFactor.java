package com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors;

import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.Contribution;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import java.util.List;

/** AT_RISK, LIFECYCLE campaigns only: the longer the silence, the more a check-in matters. */
public final class AtRiskFactor implements ScoringFactor {

    @Override
    public List<Contribution> apply(ScoringInput input) {
        if (input.campaign().kind() != CampaignKind.LIFECYCLE) {
            return List.of();
        }
        var weights = input.weights().atRisk();
        long months = input.client().monthsSinceLastContact();
        return switch (input.client().engagementState()) {
            case QUIET -> List.of(new Contribution("AT_RISK", "Quiet for " + months + " months", weights.quietPoints()));
            case DORMANT -> List.of(new Contribution("AT_RISK", "Dormant for " + months + " months", weights.dormantPoints()));
            case ACTIVE, UNREACHABLE, CLOSED -> List.of();
        };
    }
}

package com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors;

import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.Contribution;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import java.math.BigDecimal;
import java.util.List;

/** AT_RISK_VALUE, LIFECYCLE campaigns only: a high-value client going quiet or dormant. */
public final class AtRiskValueFactor implements ScoringFactor {

    @Override
    public List<Contribution> apply(ScoringInput input) {
        var weights = input.weights().atRisk();
        EngagementState state = input.client().engagementState();
        boolean drifting = state == EngagementState.QUIET || state == EngagementState.DORMANT;
        boolean highValue = input.totalInitialDeposit().compareTo(BigDecimal.valueOf(weights.highValueDepositSgd())) >= 0;
        return input.campaign().kind() == CampaignKind.LIFECYCLE && drifting && highValue
                ? List.of(new Contribution("AT_RISK_VALUE", "High-value client drifting away", weights.highValuePoints()))
                : List.of();
    }
}

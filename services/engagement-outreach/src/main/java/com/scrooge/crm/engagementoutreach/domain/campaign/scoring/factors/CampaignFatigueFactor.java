package com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors;

import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.Contribution;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import java.util.List;

/** CAMPAIGN_FATIGUE: a penalty per outbound attempt already made in this campaign. */
public final class CampaignFatigueFactor implements ScoringFactor {

    @Override
    public List<Contribution> apply(ScoringInput input) {
        long tried = input.inThisCampaign().filter(attempt -> attempt.direction() == Direction.OUTBOUND).count();
        return tried == 0
                ? List.of()
                : List.of(new Contribution("CAMPAIGN_FATIGUE", "Already tried " + Texts.times(tried) + " in this campaign",
                        (int) tried * input.weights().campaignFatigue().pointsPerAttempt()));
    }
}

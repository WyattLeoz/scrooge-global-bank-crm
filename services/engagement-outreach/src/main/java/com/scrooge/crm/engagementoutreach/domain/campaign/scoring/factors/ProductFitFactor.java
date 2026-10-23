package com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors;

import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.Contribution;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaEvaluator;
import java.util.List;

/** PRODUCT_FIT: each of the campaign's product-fit rules the client matches, up to {@code maxRules}, labelled by the rule. */
public final class ProductFitFactor implements ScoringFactor {

    @Override
    public List<Contribution> apply(ScoringInput input) {
        var weights = input.weights().productFit();
        return CriteriaEvaluator.matchingProductFit(input.campaign().productFit(), input.client()).stream()
                .limit(weights.maxRules())
                .map(rule -> new Contribution("PRODUCT_FIT", rule.label(), weights.pointsEach()))
                .toList();
    }
}

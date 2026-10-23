package com.scrooge.crm.engagementoutreach.domain.campaign.scoring;

import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityReason;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors.AtRiskFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors.AtRiskValueFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors.CampaignFatigueFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors.EngagementFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors.PriorConversionFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors.ProductFitFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors.RecentContactFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors.RecentInterestFactor;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors.ResponsivenessFactor;
import java.util.Comparator;
import java.util.List;

/**
 * The "simple algorithm" (spec §8.3, ADR 0004): a base score plus or minus fixed, configurable
 * points per factor, clamped to 0-100, tiered, and explained by its largest contributions.
 * Deterministic and pure.
 */
public final class PriorityScorer {

    private final List<ScoringFactor> factors;

    /** @param factors in the order of the spec's table; the order breaks ties between equal reasons */
    public PriorityScorer(List<ScoringFactor> factors) {
        this.factors = List.copyOf(factors);
    }

    /** The factors of spec §8.3, in table order. Register a new factor here. */
    public static List<ScoringFactor> standardFactors() {
        return List.of(
                new RecentInterestFactor(),
                new PriorConversionFactor(),
                new ProductFitFactor(),
                new ResponsivenessFactor(),
                new EngagementFactor(),
                new AtRiskFactor(),
                new AtRiskValueFactor(),
                new CampaignFatigueFactor(),
                new RecentContactFactor());
    }

    public PriorityScore score(ScoringInput input) {
        List<Contribution> contributions = factors.stream()
                .flatMap(factor -> factor.apply(input).stream())
                .filter(contribution -> contribution.points() != 0)
                .toList();

        int raw = input.weights().base() + contributions.stream().mapToInt(Contribution::points).sum();
        int score = Math.clamp(raw, 0, 100);

        // Stable sort: equal absolute points keep table order.
        List<PriorityReason> reasons = contributions.stream()
                .sorted(Comparator.comparingInt((Contribution c) -> Math.abs(c.points())).reversed())
                .limit(input.weights().topReasons())
                .map(c -> new PriorityReason(c.code(), c.text(), c.points()))
                .toList();

        return new PriorityScore(score, input.weights().tierFor(score), reasons);
    }
}

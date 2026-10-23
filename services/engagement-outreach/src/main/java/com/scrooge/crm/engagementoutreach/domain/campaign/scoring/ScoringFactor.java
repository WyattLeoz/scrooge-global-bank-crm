package com.scrooge.crm.engagementoutreach.domain.campaign.scoring;

import java.util.List;

/**
 * One line of the scoring table (spec §8.3). A new factor is one class implementing this, plus
 * one line in {@link PriorityScorer#standardFactors()} (QA-M1). Implementations are pure and
 * stateless; everything they need is in {@link ScoringInput}.
 */
public interface ScoringFactor {

    /** What this factor contributes for this client and campaign. Usually zero or one item; product fit can give more. */
    List<Contribution> apply(ScoringInput input);
}

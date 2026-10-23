package com.scrooge.crm.engagementoutreach.domain.campaign;

/** Score band. Thresholds are configuration ({@code crm.outreach.scoring.tiers}); spec defaults are 70 and 45. */
public enum PriorityTier {
    HIGH, MEDIUM, LOW;

    /**
     * @param highFrom lowest score that is HIGH
     * @param mediumFrom lowest score that is MEDIUM; must be below {@code highFrom}
     */
    public static PriorityTier fromScore(int score, int highFrom, int mediumFrom) {
        if (mediumFrom >= highFrom) {
            throw new IllegalArgumentException("mediumFrom must be below highFrom");
        }
        if (score >= highFrom) {
            return HIGH;
        }
        return score >= mediumFrom ? MEDIUM : LOW;
    }
}

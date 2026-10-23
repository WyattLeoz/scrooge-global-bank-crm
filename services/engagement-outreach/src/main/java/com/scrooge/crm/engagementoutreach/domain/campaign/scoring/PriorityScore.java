package com.scrooge.crm.engagementoutreach.domain.campaign.scoring;

import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityReason;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityTier;
import java.util.List;

/** A client's priority in one campaign: 0-100, its tier, and the largest reasons. Never a probability (ADR 0004). */
public record PriorityScore(int score, PriorityTier tier, List<PriorityReason> reasons) {

    public PriorityScore {
        reasons = List.copyOf(reasons);
    }
}

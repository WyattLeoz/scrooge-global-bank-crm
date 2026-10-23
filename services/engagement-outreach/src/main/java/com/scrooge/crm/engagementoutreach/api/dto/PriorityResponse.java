package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityReason;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityTier;
import java.util.List;

/** A score with its tier and largest reasons. */
public record PriorityResponse(int score, PriorityTier tier, List<PriorityReason> reasons) {

    /** Null when there is no score (unscored statuses). */
    public static PriorityResponse of(Integer score, PriorityTier tier, List<PriorityReason> reasons) {
        return score == null ? null : new PriorityResponse(score, tier, reasons);
    }
}

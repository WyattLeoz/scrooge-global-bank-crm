package com.scrooge.crm.engagementoutreach.domain.campaign;

/** Campaign lifecycle. Only ACTIVE campaigns produce memberships. */
public enum CampaignStatus {
    DRAFT, ACTIVE, PAUSED, ENDED
}

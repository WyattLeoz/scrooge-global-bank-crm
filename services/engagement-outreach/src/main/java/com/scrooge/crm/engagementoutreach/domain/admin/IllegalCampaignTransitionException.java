package com.scrooge.crm.engagementoutreach.domain.admin;

import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;

/** A status change the campaign lifecycle doesn't allow, e.g. reactivating an ENDED campaign: 409. */
public class IllegalCampaignTransitionException extends RuntimeException {

    public IllegalCampaignTransitionException(CampaignStatus from, CampaignStatus to) {
        super("A " + from + " campaign cannot become " + to);
    }
}

package com.scrooge.crm.engagementoutreach.domain.queue;

import java.util.UUID;

/** No such campaign, or a draft that agents cannot see: 404. */
public class CampaignNotFoundException extends RuntimeException {

    public CampaignNotFoundException(UUID campaignId) {
        super("Campaign not found: " + campaignId);
    }
}

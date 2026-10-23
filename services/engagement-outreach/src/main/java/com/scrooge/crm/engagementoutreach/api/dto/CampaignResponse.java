package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.queue.AgentCountsPort.CampaignCounts;
import java.time.LocalDate;
import java.util.UUID;

/** A campaign with the calling agent's own counts. */
public record CampaignResponse(UUID campaignId, String name, String description, CampaignKind kind, Product product,
        CampaignStatus status, LocalDate startDate, LocalDate endDate, int attemptCap, CampaignCounts myCounts) {

    public static CampaignResponse of(Campaign c, CampaignCounts counts) {
        return new CampaignResponse(c.getCampaignId(), c.getName(), c.getDescription(), c.getKind(), c.getProduct(),
                c.getStatus(), c.getStartDate(), c.getEndDate(), c.getAttemptCap(), counts);
    }
}

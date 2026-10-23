package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.queue.CampaignOverviewService.CampaignDetail;
import java.util.List;

/** One campaign: its details and the agent's counts, plus its criteria and product fit as readable lines. */
public record CampaignDetailResponse(CampaignResponse campaign, List<String> criteria, List<String> productFit) {

    public static CampaignDetailResponse from(CampaignDetail detail) {
        return new CampaignDetailResponse(CampaignResponse.of(detail.campaign(), detail.counts()), detail.criteria(),
                detail.productFit());
    }
}

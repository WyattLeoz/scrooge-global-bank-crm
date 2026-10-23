package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.queue.AgentCountsPort.Totals;
import com.scrooge.crm.engagementoutreach.domain.queue.CampaignOverviewService.AgentSummary;
import java.util.List;

/** {@code GET /me/summary}: one card per ACTIVE campaign, plus totals. */
public record AgentSummaryResponse(List<CampaignResponse> campaigns, Totals totals) {

    public static AgentSummaryResponse from(AgentSummary summary) {
        return new AgentSummaryResponse(summary.campaigns().stream()
                .map(c -> CampaignResponse.of(c.campaign(), c.counts())).toList(), summary.totals());
    }
}

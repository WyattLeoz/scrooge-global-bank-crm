package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.JsonNode;

/** {@code POST /campaigns/preview}: who would these criteria reach, and at what tier. */
public record CampaignPreviewRequest(@NotNull CampaignKind kind, Product product, @NotNull JsonNode criteria,
        JsonNode productFit) {
}

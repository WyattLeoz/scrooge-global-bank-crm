package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * A campaign as admins manage it: the full definition, its version for editing, and how many
 * clients are in each membership status across all agents. Counts only, never clients.
 */
public record CampaignAdminResponse(
        UUID campaignId, String name, String description, CampaignKind kind, Product product, CampaignStatus status,
        LocalDate startDate, LocalDate endDate, int attemptCap, JsonNode criteria, JsonNode productFit,
        BigDecimal controlShare, String createdBy, Instant createdAt, Instant updatedAt, long recordVersion,
        Map<MembershipStatus, Integer> membershipCounts) {

    public static CampaignAdminResponse of(Campaign c, Map<MembershipStatus, Integer> counts) {
        return new CampaignAdminResponse(c.getCampaignId(), c.getName(), c.getDescription(), c.getKind(), c.getProduct(),
                c.getStatus(), c.getStartDate(), c.getEndDate(), c.getAttemptCap(), c.getCriteria(), c.getProductFit(),
                c.getControlShare(), c.getCreatedBy(), c.getCreatedAt(), c.getUpdatedAt(), c.getRecordVersion(), counts);
    }
}

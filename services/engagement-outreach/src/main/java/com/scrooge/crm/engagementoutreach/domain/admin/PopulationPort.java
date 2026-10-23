package com.scrooge.crm.engagementoutreach.domain.admin;

import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Whole-population reads for admin aggregates. Counts and per-client facts used only to count. */
public interface PopulationPort {

    /** Products each client has CONVERTED to, in one query (for the criteria preview). */
    Map<UUID, Set<Product>> convertedProducts();

    /** Memberships of one campaign by status, across all agents. */
    Map<MembershipStatus, Integer> statusCounts(UUID campaignId);
}

package com.scrooge.crm.engagementoutreach.domain.membership;

import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import java.util.UUID;

/**
 * A membership whose status changed in a recompute, for the write path's effects (spec §9).
 *
 * @param from the status before; {@code null} if the client had no row for this campaign
 */
public record MembershipChange(UUID campaignId, String campaignName, MembershipStatus from, MembershipStatus to) {
}

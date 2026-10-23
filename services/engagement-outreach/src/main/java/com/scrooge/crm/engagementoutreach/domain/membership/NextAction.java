package com.scrooge.crm.engagementoutreach.domain.membership;

import java.util.UUID;

/**
 * What the agent should do next with one client.
 *
 * @param campaignId the campaign to call for; null for a callback with no campaign
 * @param why one line for the agent, e.g. "FD Promo · High priority" or "Dormant for 14 months"
 */
public record NextAction(ActionKind kind, UUID campaignId, String why) {
}

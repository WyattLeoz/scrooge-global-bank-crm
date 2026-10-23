package com.scrooge.crm.engagementoutreach.domain.queue;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Aggregate counts over one agent's clients, for the summary cards and campaign lists. CLOSED and
 * UNREACHABLE clients are not counted, matching the lists.
 */
public interface AgentCountsPort {

    /** Per campaign; a campaign with nothing to count may be missing from the map. */
    Map<UUID, CampaignCounts> perCampaign(String agentId, Instant endOfToday, Instant weekStart);

    Totals totals(String agentId, Instant endOfToday, Instant weekStart);

    /**
     * @param callbacksDueToday OPEN callbacks for this campaign due before the end of today (overdue included)
     * @param contactedThisWeek distinct clients with an outbound attempt in this campaign since Monday (SGT)
     * @param convertedThisWeek CONVERTED attempts in this campaign since Monday (SGT)
     */
    record CampaignCounts(int eligible, int highTier, int limited, int converted, int callbacksDueToday,
            int contactedThisWeek, int convertedThisWeek) {

        public static final CampaignCounts NONE = new CampaignCounts(0, 0, 0, 0, 0, 0, 0);
    }

    /** Across all campaigns, and callbacks with no campaign; clients counted once. */
    record Totals(int eligibleClients, int callbacksDueToday, int contactedThisWeek, int convertedThisWeek) {
    }
}

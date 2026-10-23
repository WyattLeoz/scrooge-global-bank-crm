package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.domain.stats.CampaignStats;
import com.scrooge.crm.engagementoutreach.domain.stats.CampaignStatsService;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Campaign statistics (spec §14). Admins see every agent; an agent gets the same shape built
 * from their own attempts and clients only. Aggregates only, never client rows.
 */
@RestController
class StatsController {

    private final CampaignStatsService stats;

    StatsController(CampaignStatsService stats) {
        this.stats = stats;
    }

    /** {@code from} and {@code to} bound attempts by when they happened, [from, to). */
    @GetMapping("/api/v1/outreach/campaigns/{campaignId}/stats")
    ResponseEntity<CampaignStats> stats(CallingUser caller, @PathVariable UUID campaignId,
            @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to) {
        String agentId = caller.role().isAdmin() ? null : caller.userId();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(stats.stats(campaignId, agentId, from, to));
    }
}

package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.api.dto.AgentSummaryResponse;
import com.scrooge.crm.engagementoutreach.api.dto.CampaignDetailResponse;
import com.scrooge.crm.engagementoutreach.api.dto.CampaignResponse;
import com.scrooge.crm.engagementoutreach.api.dto.PageResponse;
import com.scrooge.crm.engagementoutreach.api.dto.QueueResponse;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityTier;
import com.scrooge.crm.engagementoutreach.domain.membership.ActionKind;
import com.scrooge.crm.engagementoutreach.domain.queue.CampaignOverviewService;
import com.scrooge.crm.engagementoutreach.domain.queue.QueueItem;
import com.scrooge.crm.engagementoutreach.domain.queue.QueueService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The agent dashboards (spec §8.4, §10): Today queue, campaign lists and the home summary. AGENT only. */
@RestController
@RequestMapping("/api/v1/outreach")
class QueueController {

    private final QueueService queues;
    private final CampaignOverviewService overview;

    QueueController(QueueService queues, CampaignOverviewService overview) {
        this.queues = queues;
        this.overview = overview;
    }

    /** Who to contact today, each client once. */
    @GetMapping("/queue")
    ResponseEntity<QueueResponse> today(
            CallingUser caller,
            @RequestParam(required = false) ActionKind kind,
            @RequestParam(defaultValue = "" + QueueService.DEFAULT_LIMIT) @Min(1) @Max(QueueService.MAX_LIMIT) int limit) {
        caller.requireAgent();
        return noStore(new QueueResponse(queues.today(caller.userId(), kind, limit)));
    }

    @GetMapping("/campaigns")
    ResponseEntity<List<CampaignResponse>> campaigns(CallingUser caller,
            @RequestParam(defaultValue = "false") boolean includeEnded) {
        caller.requireAgent();
        return noStore(overview.campaigns(caller.userId(), includeEnded).stream()
                .map(c -> CampaignResponse.of(c.campaign(), c.counts())).toList());
    }

    @GetMapping("/campaigns/{campaignId}")
    ResponseEntity<CampaignDetailResponse> campaign(CallingUser caller, @PathVariable UUID campaignId) {
        caller.requireAgent();
        return noStore(CampaignDetailResponse.from(overview.campaign(caller.userId(), campaignId)));
    }

    /** Who to contact for one campaign, ranked. Any status can be listed; LIMITED shows when each client frees up. */
    @GetMapping("/campaigns/{campaignId}/queue")
    ResponseEntity<PageResponse<QueueItem>> campaignQueue(
            CallingUser caller,
            @PathVariable UUID campaignId,
            @RequestParam(defaultValue = "ELIGIBLE") MembershipStatus status,
            @RequestParam(required = false) PriorityTier tier,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        caller.requireAgent();
        var items = queues.campaignQueue(caller.userId(), campaignId, status, tier, PageRequest.of(page, size));
        return noStore(PageResponse.of(items, item -> item));
    }

    @GetMapping("/me/summary")
    ResponseEntity<AgentSummaryResponse> summary(CallingUser caller) {
        caller.requireAgent();
        return noStore(AgentSummaryResponse.from(overview.summary(caller.userId())));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}

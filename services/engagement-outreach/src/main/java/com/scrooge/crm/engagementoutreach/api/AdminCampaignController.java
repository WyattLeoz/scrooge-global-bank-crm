package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.api.dto.CampaignAdminResponse;
import com.scrooge.crm.engagementoutreach.api.dto.CampaignDefinitionRequest;
import com.scrooge.crm.engagementoutreach.api.dto.CampaignPreviewRequest;
import com.scrooge.crm.engagementoutreach.domain.admin.AdminValidationException;
import com.scrooge.crm.engagementoutreach.domain.admin.CampaignAdminService;
import com.scrooge.crm.engagementoutreach.domain.admin.CampaignPreviewService;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Campaign management (spec §10 admin, FR-7). ADMIN or ROOT_ADMIN only. Responses are campaign
 * definitions and counts, never client lists. The admin reads live under {@code /admin} so the
 * agent's {@code GET /campaigns} keeps its meaning.
 */
@RestController
class AdminCampaignController {

    private final CampaignAdminService campaigns;
    private final CampaignPreviewService previews;

    AdminCampaignController(CampaignAdminService campaigns, CampaignPreviewService previews) {
        this.campaigns = campaigns;
        this.previews = previews;
    }

    @GetMapping("/api/v1/outreach/admin/campaigns")
    ResponseEntity<List<CampaignAdminResponse>> all(CallingUser caller) {
        caller.requireAdmin();
        return noStore(campaigns.allWithCounts().stream()
                .map(c -> CampaignAdminResponse.of(c.campaign(), c.membershipCounts())).toList());
    }

    @GetMapping("/api/v1/outreach/admin/campaigns/{campaignId}")
    ResponseEntity<CampaignAdminResponse> one(CallingUser caller, @PathVariable UUID campaignId) {
        caller.requireAdmin();
        var result = campaigns.getWithCounts(campaignId);
        return noStore(CampaignAdminResponse.of(result.campaign(), result.membershipCounts()));
    }

    /** {@code 201} as a DRAFT; {@code 200} with the same campaign when the Idempotency-Key was already used. */
    @PostMapping("/api/v1/outreach/campaigns")
    ResponseEntity<CampaignAdminResponse> create(CallingUser caller,
            @RequestHeader("Idempotency-Key") @Size(min = 1, max = 100) String idempotencyKey,
            @Valid @RequestBody CampaignDefinitionRequest request) {
        caller.requireAdmin();
        var created = campaigns.createWithCounts(caller.userId(), request.toDefinition(), idempotencyKey);
        return ResponseEntity.status(created.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(CampaignAdminResponse.of(created.campaign(),
                        created.membershipCounts()));
    }

    /** Full replacement; {@code 409} when {@code recordVersion} is not the current one. */
    @PutMapping("/api/v1/outreach/campaigns/{campaignId}")
    ResponseEntity<CampaignAdminResponse> update(CallingUser caller, @PathVariable UUID campaignId,
            @Valid @RequestBody CampaignDefinitionRequest request) {
        caller.requireAdmin();
        if (request.recordVersion() == null) {
            throw new AdminValidationException("recordVersion", "Required when editing");
        }
        var campaign = campaigns.updateWithCounts(caller.userId(), campaignId, request.toDefinition(), request.recordVersion());
        return ResponseEntity.ok(CampaignAdminResponse.of(campaign.campaign(), campaign.membershipCounts()));
    }

    @PostMapping("/api/v1/outreach/campaigns/{campaignId}/activate")
    ResponseEntity<CampaignAdminResponse> activate(CallingUser caller, @PathVariable UUID campaignId) {
        return status(caller, campaignId, CampaignStatus.ACTIVE);
    }

    @PostMapping("/api/v1/outreach/campaigns/{campaignId}/pause")
    ResponseEntity<CampaignAdminResponse> pause(CallingUser caller, @PathVariable UUID campaignId) {
        return status(caller, campaignId, CampaignStatus.PAUSED);
    }

    @PostMapping("/api/v1/outreach/campaigns/{campaignId}/end")
    ResponseEntity<CampaignAdminResponse> end(CallingUser caller, @PathVariable UUID campaignId) {
        return status(caller, campaignId, CampaignStatus.ENDED);
    }

    /** Counts only: how many clients match, by state, agent and tier, and which condition excludes most. */
    @PostMapping("/api/v1/outreach/campaigns/preview")
    ResponseEntity<CampaignPreviewService.Preview> preview(CallingUser caller,
            @Valid @RequestBody CampaignPreviewRequest request) {
        caller.requireAdmin();
        return noStore(previews.preview(request.kind(), request.product(), request.criteria(), request.productFit()));
    }

    /** Same status again is a no-op {@code 200}; an illegal change is {@code 409}. */
    private ResponseEntity<CampaignAdminResponse> status(CallingUser caller, UUID campaignId, CampaignStatus target) {
        caller.requireAdmin();
        var change = campaigns.changeStatus(caller.userId(), campaignId, target);
        return ResponseEntity.ok(CampaignAdminResponse.of(change.campaign(), change.membershipCounts()));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}

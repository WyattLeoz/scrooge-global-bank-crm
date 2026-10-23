package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.api.dto.AttemptResponse;
import com.scrooge.crm.engagementoutreach.api.dto.ClientOutreachProfileResponse;
import com.scrooge.crm.engagementoutreach.api.dto.PageResponse;
import com.scrooge.crm.engagementoutreach.api.dto.TimelineEntryResponse;
import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.history.AttemptFilter;
import com.scrooge.crm.engagementoutreach.domain.history.ClientHistoryService;
import com.scrooge.crm.engagementoutreach.domain.history.TimelineType;
import com.scrooge.crm.engagementoutreach.domain.profile.ClientProfileService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The agent's client page (spec §10): outreach profile, detailed attempts and merged timeline.
 * AGENT only, and only for the agent's own clients; anything else is a 404. Responses hold
 * client data, so they are never cached.
 */
@RestController
@RequestMapping("/api/v1/outreach/clients/{clientId}")
class ClientController {

    private final ClientProfileService profiles;
    private final ClientHistoryService history;

    ClientController(ClientProfileService profiles, ClientHistoryService history) {
        this.profiles = profiles;
        this.history = history;
    }

    @GetMapping
    ResponseEntity<ClientOutreachProfileResponse> profile(CallingUser caller, @PathVariable UUID clientId) {
        caller.requireAgent();
        return noStore(ClientOutreachProfileResponse.from(profiles.profile(caller.userId(), clientId)));
    }

    @GetMapping("/attempts")
    ResponseEntity<PageResponse<AttemptResponse>> attempts(
            CallingUser caller,
            @PathVariable UUID clientId,
            @RequestParam(required = false) UUID campaignId,
            @RequestParam(required = false) Outcome outcome,
            @RequestParam(required = false) Channel channel,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        caller.requireAgent();
        var attempts = history.attempts(caller.userId(), clientId,
                new AttemptFilter(campaignId, outcome, channel, from, to), PageRequest.of(page, size));
        return noStore(PageResponse.of(attempts, AttemptResponse::from));
    }

    @GetMapping("/timeline")
    ResponseEntity<PageResponse<TimelineEntryResponse>> timeline(
            CallingUser caller,
            @PathVariable UUID clientId,
            @RequestParam(required = false) Set<TimelineType> types,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        caller.requireAgent();
        Set<TimelineType> selected = types == null || types.isEmpty() ? EnumSet.allOf(TimelineType.class) : types;
        var entries = history.timeline(caller.userId(), clientId, selected, PageRequest.of(page, size));
        return noStore(PageResponse.of(entries, TimelineEntryResponse::from));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}

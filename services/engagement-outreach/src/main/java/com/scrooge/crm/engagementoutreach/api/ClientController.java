package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.api.dto.AttemptResponse;
import com.scrooge.crm.engagementoutreach.api.dto.PageResponse;
import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.history.AttemptFilter;
import com.scrooge.crm.engagementoutreach.domain.history.ClientHistoryService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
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
 * A client's attempt history. AGENT only, and only when Client Management lets the caller read
 * it; anything else is a 404. Responses hold client data, so they are never cached.
 */
@RestController
@RequestMapping("/api/v1/outreach/clients/{clientId}")
class ClientController {

    private final ClientHistoryService history;

    ClientController(ClientHistoryService history) {
        this.history = history;
    }

    @GetMapping("/attempts")
    ResponseEntity<PageResponse<AttemptResponse>> attempts(
            CallingUser caller,
            @PathVariable UUID clientId,
            @RequestParam(required = false) Outcome outcome,
            @RequestParam(required = false) Channel channel,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        caller.requireAgent();
        var attempts = history.attempts(caller.userId(), clientId, new AttemptFilter(outcome, channel, from, to),
                PageRequest.of(page, size));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(PageResponse.of(attempts, AttemptResponse::from));
    }
}

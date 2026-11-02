package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.api.dto.LogAttemptRequest;
import com.scrooge.crm.engagementoutreach.api.dto.LogAttemptResponse;
import com.scrooge.crm.engagementoutreach.domain.attempt.AttemptLoggingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Logging a contact attempt. AGENT only, and only when Client Management lets the caller record outreach. */
@RestController
class AttemptController {

    private final AttemptLoggingService logging;

    AttemptController(AttemptLoggingService logging) {
        this.logging = logging;
    }

    /** {@code 201} when recorded; {@code 200} with the original body when the Idempotency-Key was already used. */
    @PostMapping("/api/v1/outreach/clients/{clientId}/attempts")
    ResponseEntity<LogAttemptResponse> log(
            CallingUser caller,
            @PathVariable UUID clientId,
            @RequestHeader("Idempotency-Key") @Size(min = 1, max = 100) String idempotencyKey,
            @Valid @RequestBody LogAttemptRequest request) {
        caller.requireAgent();
        AttemptLoggingService.Logged logged = logging.log(caller.userId(), clientId, request.toCommand(),
                idempotencyKey);
        return ResponseEntity.status(logged.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(LogAttemptResponse.from(logged.result()));
    }
}

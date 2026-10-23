package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.api.dto.LogAttemptRequest;
import com.scrooge.crm.engagementoutreach.api.dto.LogAttemptResponse;
import com.scrooge.crm.engagementoutreach.domain.attempt.AttemptLoggingService;
import com.scrooge.crm.engagementoutreach.domain.attempt.CallbackService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Logging a contact attempt (spec §9) and cancelling a callback. AGENT only, own clients only. */
@RestController
class AttemptController {

    private final AttemptLoggingService logging;
    private final CallbackService callbacks;

    AttemptController(AttemptLoggingService logging, CallbackService callbacks) {
        this.logging = logging;
        this.callbacks = callbacks;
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

    /** {@code 204}, also when the callback was already cancelled or done. */
    @DeleteMapping("/api/v1/outreach/callbacks/{callbackId}")
    ResponseEntity<Void> cancelCallback(CallingUser caller, @PathVariable UUID callbackId) {
        caller.requireAgent();
        callbacks.cancel(caller.userId(), callbackId);
        return ResponseEntity.noContent().build();
    }
}

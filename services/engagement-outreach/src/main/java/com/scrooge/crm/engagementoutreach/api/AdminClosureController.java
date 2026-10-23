package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.api.dto.ClosureRequest;
import com.scrooge.crm.engagementoutreach.api.dto.ClosureResponse;
import com.scrooge.crm.engagementoutreach.api.dto.ReopenRequest;
import com.scrooge.crm.engagementoutreach.domain.admin.ClosureAdminService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Admin closures and reopens (spec §10, Q5: closures only). ADMIN or ROOT_ADMIN only. */
@RestController
class AdminClosureController {

    private final ClosureAdminService closures;

    AdminClosureController(ClosureAdminService closures) {
        this.closures = closures;
    }

    @PostMapping("/api/v1/outreach/clients/{clientId}/closures")
    ResponseEntity<ClosureResponse> close(CallingUser caller, @PathVariable UUID clientId,
            @RequestHeader("Idempotency-Key") @Size(min = 1, max = 100) String idempotencyKey,
            @Valid @RequestBody ClosureRequest request) {
        caller.requireAdmin();
        var result = closures.close(caller.userId(), clientId, request.reason(), idempotencyKey);
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(ClosureResponse.of(result.closure()));
    }

    /** Naturally idempotent: reopening an already reopened closure returns it unchanged. */
    @PostMapping("/api/v1/outreach/clients/{clientId}/closures/{closureId}/reopen")
    ResponseEntity<ClosureResponse> reopen(CallingUser caller, @PathVariable UUID clientId,
            @PathVariable UUID closureId, @RequestBody ReopenRequest request) {
        caller.requireAdmin();
        return ResponseEntity.ok(ClosureResponse.of(
                closures.reopen(caller.userId(), clientId, closureId, request.reason()).closure()));
    }
}

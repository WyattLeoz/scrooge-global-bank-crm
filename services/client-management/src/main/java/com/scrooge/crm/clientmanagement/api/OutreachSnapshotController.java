package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshot;
import com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshotService;
import com.scrooge.crm.clientmanagement.domain.outreach.SnapshotException;
import com.scrooge.crm.clientmanagement.domain.security.OutreachMachineIdentity;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@ApiResponses({
    @ApiResponse(responseCode = "400", description = "Invalid empty-body, key, cursor or page size", content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
    @ApiResponse(responseCode = "401", description = "Missing or invalid machine access token", content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
    @ApiResponse(responseCode = "403", description = "Not the registered Outreach machine or lacks facts scope", content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
    @ApiResponse(responseCode = "404", description = "Unknown or foreign export", content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
    @ApiResponse(responseCode = "410", description = "Expired export/key; persist a new run/key", content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
    @ApiResponse(responseCode = "503", description = "Capture/storage unavailable; Retry-After: 5", content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem")))
})
@RestController
@RequestMapping("/internal/v1/outreach-client-snapshots")
public class OutreachSnapshotController {
    private final OutreachSnapshotService snapshots;
    public OutreachSnapshotController(OutreachSnapshotService snapshots) { this.snapshots = snapshots; }

    @PostMapping(consumes = "application/json", produces = "application/json")
    @Operation(operationId = "createOutreachClientSnapshot", summary = "Capture consistent minimal client facts",
        security = @SecurityRequirement(name = "bearerAuth", scopes = {OutreachSnapshotService.FACTS_SCOPE}))
    @ApiResponse(responseCode = "201", description = "New immutable export", content = @Content(mediaType = "application/json", schema = @Schema(implementation = OutreachSnapshot.Manifest.class)))
    @ApiResponse(responseCode = "200", description = "Same-key replay of the original manifest", content = @Content(mediaType = "application/json", schema = @Schema(implementation = OutreachSnapshot.Manifest.class)))
    public ResponseEntity<OutreachSnapshot.Manifest> create(Authentication authentication,
            @RequestHeader("Idempotency-Key") UUID key, @RequestBody Map<String, Object> body) {
        var caller = caller(authentication);
        if (!body.isEmpty()) throw new SnapshotException(SnapshotException.Kind.INVALID_REQUEST);
        var result = snapshots.create(caller, key);
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore()).body(result.manifest());
    }

    @GetMapping(path = "/{snapshotId}", produces = "application/json")
    @Operation(operationId = "getOutreachClientSnapshot", summary = "Read a captured export manifest",
        security = @SecurityRequirement(name = "bearerAuth", scopes = {OutreachSnapshotService.FACTS_SCOPE}))
    @ApiResponse(responseCode = "200", description = "Original live manifest", content = @Content(mediaType = "application/json", schema = @Schema(implementation = OutreachSnapshot.Manifest.class)))
    public ResponseEntity<OutreachSnapshot.Manifest> manifest(Authentication authentication,
            @PathVariable UUID snapshotId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(snapshots.manifest(caller(authentication), snapshotId));
    }

    @GetMapping(path = "/{snapshotId}/clients", produces = "application/json")
    @Operation(operationId = "pageOutreachClientSnapshot", summary = "Page immutable minimal client facts",
        security = @SecurityRequirement(name = "bearerAuth", scopes = {OutreachSnapshotService.FACTS_SCOPE}))
    @ApiResponse(responseCode = "200", description = "Stable page ordered by database UUID ordering", content = @Content(mediaType = "application/json", schema = @Schema(implementation = OutreachSnapshot.Page.class)))
    public ResponseEntity<OutreachSnapshot.Page> page(Authentication authentication,
            @PathVariable UUID snapshotId, @RequestParam(required = false) UUID cursor,
            @RequestParam(defaultValue = "100") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(snapshots.page(caller(authentication), snapshotId, cursor, size));
    }

    private static OutreachMachineIdentity caller(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof OutreachMachineIdentity machine)
                || authentication.getAuthorities().stream().noneMatch(a ->
                    a.getAuthority().equals("SCOPE_" + OutreachSnapshotService.FACTS_SCOPE)))
            throw new ClientForbiddenException();
        return machine;
    }

    @ExceptionHandler(SnapshotException.class)
    ResponseEntity<ProblemDetail> snapshotFailure(SnapshotException failure, HttpServletRequest request) {
        HttpStatus status = switch (failure.kind()) {
            case INVALID_REQUEST -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case EXPIRED -> HttpStatus.GONE;
            case INVALID_SOURCE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return problem(status, failure.getMessage(), request);
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ProblemDetail> storageFailure(DataAccessException failure, HttpServletRequest request) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Snapshot storage is temporarily unavailable", request);
    }

    // These are not DataAccessExceptions. Keep the translation local to the snapshot API;
    // unexpected transaction/programming failures retain the shared exception behavior.
    @ExceptionHandler({CannotCreateTransactionException.class, TransactionTimedOutException.class})
    ResponseEntity<ProblemDetail> transactionUnavailable(TransactionException failure, HttpServletRequest request) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Snapshot storage is temporarily unavailable", request);
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String detail, HttpServletRequest request) {
        var problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("https://api.scrooge.example/problems/outreach-snapshot-"
                + status.value()));
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("correlationId", CorrelationIdFilter.correlationId(request));
        var response = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
        if (status == HttpStatus.SERVICE_UNAVAILABLE) response.header("Retry-After", "5");
        return response.body(problem);
    }
}

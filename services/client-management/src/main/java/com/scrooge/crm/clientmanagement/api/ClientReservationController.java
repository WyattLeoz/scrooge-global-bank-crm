package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.AcquireReservationRequest;
import com.scrooge.crm.clientmanagement.api.dto.ReleaseReservationRequest;
import com.scrooge.crm.clientmanagement.api.dto.ReservationResponse;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycleReservation;
import com.scrooge.crm.clientmanagement.domain.client.ClientReservationService;
import com.scrooge.crm.clientmanagement.infrastructure.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/client-lifecycle-reservations")
@Tag(name = "Client Lifecycle Reservations", description = "Internal service-to-service client lifecycle reservations")
public class ClientReservationController {

    private final ClientReservationService reservationService;

    public ClientReservationController(ClientReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "acquireLifecycleReservation",
        summary = "Acquire client lifecycle reservation",
        description = "Acquires an exclusive timed reservation on an active, approved client to close the check-create-delete race during account creation. Zero PII is returned.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/internal.access"}),
        parameters = {
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, description = "Caller idempotency key", required = true, schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "201",
            description = "Lifecycle reservation acquired successfully",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ReservationResponse.class))
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Validation error or malformed request",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Missing, expired, or invalid machine bearer token",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "403",
            description = "Insufficient scope (requires client-management/internal.access)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "409",
            description = "Client in ineligible lifecycle state, unverified, or undergoing deletion",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "503",
            description = "Downstream dependency unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public ResponseEntity<ReservationResponse> acquireReservation(
        @RequestHeader(name = "Idempotency-Key") String idempotencyKey,
        @Valid @RequestBody AcquireReservationRequest request
    ) {
        ClientLifecycleReservation reservation = reservationService.acquireReservation(
            request.clientId(),
            request.requestingActorId(),
            request.legalEntityId(),
            request.resolvedLeaseDuration(),
            idempotencyKey
        );

        ReservationResponse response = ReservationResponse.from(reservation);
        return ResponseEntity.created(URI.create("/internal/v1/client-lifecycle-reservations/" + reservation.reservationId()))
            .body(response);
    }

    @PostMapping(path = "/{reservationId}/commit", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "commitLifecycleReservation",
        summary = "Commit client lifecycle reservation",
        description = "Confirms successful account persistence in Account Management. Trusted confirmation may arrive after lease expiry.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/internal.access"}),
        parameters = {
            @Parameter(name = "reservationId", in = ParameterIn.PATH, description = "Reservation identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Reservation committed successfully",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ReservationResponse.class))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Missing, expired, or invalid machine bearer token",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "403",
            description = "Insufficient scope (requires client-management/internal.access)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "404",
            description = "Reservation not found",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "409",
            description = "Reservation was explicitly released after account creation failed",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public ResponseEntity<ReservationResponse> commitReservation(
        @PathVariable UUID reservationId
    ) {
        ClientLifecycleReservation reservation = reservationService.commitReservation(reservationId);
        return ResponseEntity.ok(ReservationResponse.from(reservation));
    }

    @PostMapping(path = "/{reservationId}/release", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "releaseLifecycleReservation",
        summary = "Release client lifecycle reservation",
        description = "Releases an active reservation when account creation is aborted or failed, immediately unblocking client lifecycle operations.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/internal.access"}),
        parameters = {
            @Parameter(name = "reservationId", in = ParameterIn.PATH, description = "Reservation identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Reservation released successfully",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ReservationResponse.class))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Missing, expired, or invalid machine bearer token",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "403",
            description = "Insufficient scope (requires client-management/internal.access)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "404",
            description = "Reservation not found",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public ResponseEntity<ReservationResponse> releaseReservation(
        @PathVariable UUID reservationId,
        @RequestBody(required = false) ReleaseReservationRequest request
    ) {
        String reason = request != null ? request.reason() : null;
        ClientLifecycleReservation reservation = reservationService.releaseReservation(reservationId, reason);
        return ResponseEntity.ok(ReservationResponse.from(reservation));
    }
}

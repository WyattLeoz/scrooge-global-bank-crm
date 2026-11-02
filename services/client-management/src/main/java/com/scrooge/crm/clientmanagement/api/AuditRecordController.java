package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.ClientAuditRecordResponse;
import com.scrooge.crm.clientmanagement.domain.client.ClientAuditRecordService;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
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
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The values a client audit event changed. The shared audit log in User Management has who did what
 * and when; this service keeps the before and after values encrypted and decrypts one event for an
 * Admin on request.
 */
@RestController
@RequestMapping("/api/v1/audit-records")
@Tag(name = "Client audit records", description = "Before and after values of client record changes, for Admins")
public class AuditRecordController {

    private final ClientAuditRecordService records;

    public AuditRecordController(ClientAuditRecordService records) {
        this.records = records;
    }

    @GetMapping(path = "/{eventId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "getClientAuditRecord",
        summary = "Get what a client audit event changed",
        description = "Decrypts the before and after values of one client create, update, delete or verification event for an Admin in the event's legal entity. The look is itself audited as a client read.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"}),
        parameters = {
            @Parameter(name = "eventId", in = ParameterIn.PATH, description = "Audit event identifier, as in the shared audit log", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "The event's changes", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ClientAuditRecordResponse.class))),
        @ApiResponse(responseCode = "400", description = "Malformed event ID", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Only Admins read audit records", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "No client record change with this ID in the caller's legal entity", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Downstream authorization dependency unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<ClientAuditRecordResponse> getRecord(
        @PathVariable("eventId") UUID eventId,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest request
    ) {
        return ResponseEntity.ok(ClientAuditRecordResponse.from(records.get(eventId, actor, correlationId(request))));
    }

    private static String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        return value instanceof String string ? string : "unavailable";
    }
}

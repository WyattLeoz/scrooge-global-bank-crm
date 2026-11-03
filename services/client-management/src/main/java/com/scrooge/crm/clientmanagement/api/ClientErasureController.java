package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.ClientErasureResponse;
import com.scrooge.crm.clientmanagement.domain.client.ClientErasureService;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/clients")
@Tag(name = "Clients", description = "Agent client-profile lifecycle management")
public class ClientErasureController {

    private final ClientErasureService erasure;

    public ClientErasureController(ClientErasureService erasure) {
        this.erasure = erasure;
    }

    @PostMapping(path = "/{clientId}/erasure", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "eraseClient",
        summary = "Erase a client's personal data (GDPR Art. 17)",
        description = "Admin only. Replaces the client's name, date of birth, email, phone, address and NRIC/FIN, "
            + "deletes their notes, reminders and onboarding documents (S3 files included), and keeps the client "
            + "ID as a soft-deleted tombstone. Audits CLIENT_ERASED with IDs only and publishes client.erased, on "
            + "which the case service and Engagement & Outreach remove their copies. A client with open accounts "
            + "must have them closed first. Erasing an erased client changes nothing and returns the first erasure.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.write"}),
        parameters = {
            @Parameter(name = "clientId", in = ParameterIn.PATH, description = "Unique client identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Client erased, or already erased",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ClientErasureResponse.class))),
        @ApiResponse(responseCode = "400", description = "Malformed client ID parameter",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Only an Admin may erase a client",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "No such client in the Admin's legal entity",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "409", description = "The client has open accounts or an account being opened",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Authorization, audit or document storage unavailable; nothing was erased",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<ClientErasureResponse> eraseClient(
        @PathVariable("clientId") UUID clientId,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest request
    ) {
        Object correlation = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        var result = erasure.erase(clientId, actor, correlation instanceof String id ? id : "unavailable");
        return ResponseEntity.ok(new ClientErasureResponse(result.clientId(), result.erasedAt(), result.alreadyErased()));
    }
}

package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.ClientEligibilityCheckRequest;
import com.scrooge.crm.clientmanagement.api.dto.ClientEligibilityCheckResponse;
import com.scrooge.crm.clientmanagement.domain.client.ClientEligibilityDecision;
import com.scrooge.crm.clientmanagement.domain.client.ClientService;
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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/client-eligibility-checks")
@Tag(name = "Client Eligibility", description = "Internal service-to-service client eligibility verification")
public class ClientEligibilityController {

    private final ClientService clientService;

    public ClientEligibilityController(ClientService clientService) {
        this.clientService = clientService;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "checkClientEligibility",
        summary = "Check client eligibility for account creation",
        description = "Evaluates whether a client exists, belongs to the deployment legal entity, is owned by the requesting actor, is active, and is approved for account creation. Zero PII is returned.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/internal.access"}),
        parameters = {
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Client eligibility check evaluated successfully",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ClientEligibilityCheckResponse.class))
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Malformed request payload",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Missing, expired, or invalid machine bearer token",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "403",
            description = "Token lacks required client-management/internal.access scope",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "503",
            description = "Downstream dependency unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public ResponseEntity<ClientEligibilityCheckResponse> checkEligibility(
        @Valid @RequestBody ClientEligibilityCheckRequest request
    ) {
        ClientEligibilityDecision decision = clientService.checkEligibility(
            request.clientId(),
            request.requestingActorId(),
            request.legalEntityId()
        );

        ClientEligibilityCheckResponse response = new ClientEligibilityCheckResponse(
            decision.eligible(),
            decision.clientId(),
            decision.legalEntityId(),
            decision.lifecycle(),
            decision.verificationStatus(),
            decision.reason(),
            decision.checkedAt()
        );

        return ResponseEntity.ok(response);
    }
}

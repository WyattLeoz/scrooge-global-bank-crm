package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.ClientAccessDecisionRequest;
import com.scrooge.crm.clientmanagement.api.dto.ClientAccessDecisionResponse;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecisionService;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction;
import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.security.OutreachMachineIdentity;
import org.springframework.security.core.Authentication;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/client-access-decisions")
@Tag(name = "Client Access Decisions", description = "Internal client ownership and lifecycle decisions")
public class ClientAccessDecisionController {

    private final ClientAccessDecisionService decisions;

    public ClientAccessDecisionController(ClientAccessDecisionService decisions) {
        this.decisions = decisions;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "decideClientAccess",
        summary = "Decide whether an actor may access accounts for a client",
        description = "Checks client ownership, legal entity and lifecycle without returning PII. "
            + "The Outreach machine identity may ask only for RECORD_OUTREACH or READ_OUTREACH_HISTORY "
            + "in its own legal entity, and no other caller may ask for those two actions.",
        security = @SecurityRequirement(
            name = OpenApiConfig.BEARER_AUTH,
            scopes = {"client-management/internal.access"}
        ),
        parameters = @Parameter(
            name = "X-Correlation-ID",
            in = ParameterIn.HEADER,
            description = "Caller correlation ID",
            schema = @Schema(type = "string")
        )
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Access decision evaluated successfully",
            content = @Content(
                mediaType = MediaType.APPLICATION_JSON_VALUE,
                schema = @Schema(implementation = ClientAccessDecisionResponse.class)
            )
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Malformed request payload",
            content = @Content(
                mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                schema = @Schema(ref = "#/components/schemas/Problem")
            )
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Missing, expired, or invalid machine bearer token",
            content = @Content(
                mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                schema = @Schema(ref = "#/components/schemas/Problem")
            )
        ),
        @ApiResponse(
            responseCode = "403",
            description = "Token lacks client-management/internal.access scope, or the caller may not ask "
                + "for this action or legal entity",
            content = @Content(
                mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                schema = @Schema(ref = "#/components/schemas/Problem")
            )
        )
    })
    public ClientAccessDecisionResponse decide(@Valid @RequestBody ClientAccessDecisionRequest request,
            Authentication authentication) {
        Object caller = authentication == null ? null : authentication.getPrincipal();
        boolean outreachAction = ClientAccessAction.OUTREACH.contains(request.action());
        if (caller instanceof OutreachMachineIdentity machine) {
            if (!outreachAction || !machine.legalEntityId().equals(request.legalEntityId())) {
                throw new ClientForbiddenException();
            }
        } else if (outreachAction) {
            // Outreach actions are reserved for the dedicated outreach machine caller.
            throw new ClientForbiddenException();
        }
        return ClientAccessDecisionResponse.from(decisions.decide(
            request.clientId(),
            request.requestingActorId(),
            request.legalEntityId(),
            request.action()
        ));
    }
}

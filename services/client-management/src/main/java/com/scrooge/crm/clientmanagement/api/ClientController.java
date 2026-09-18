package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.ClientResponse;
import com.scrooge.crm.clientmanagement.api.dto.CreateClientRequest;
import com.scrooge.crm.clientmanagement.domain.Actor;
import com.scrooge.crm.clientmanagement.domain.Client;
import com.scrooge.crm.clientmanagement.domain.ClientService;
import com.scrooge.crm.clientmanagement.infrastructure.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/clients")
@Tag(name = "Clients", description = "Agent client-profile lifecycle management")
public class ClientController {

    private final ClientService clientService;

    public ClientController(ClientService clientService) {
        this.clientService = clientService;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "createClient",
        summary = "Create client profile",
        description = "Creates an unverified, inactive client profile and atomically records creation audit and email notification intent.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.write"}),
        parameters = {
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "201",
            description = "Client profile created successfully",
            headers = @Header(name = "Location", description = "URI of the created client", schema = @Schema(type = "string")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ClientResponse.class))
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Validation error or malformed request",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Authentication required or session rejected",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "403",
            description = "Operation forbidden for current role, account status, or entity",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "409",
            description = "Resource conflict with existing unique email or phone",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "503",
            description = "Downstream authorization dependency unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public ResponseEntity<ClientResponse> createClient(
        @Valid @RequestBody CreateClientRequest request,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        String correlationId = correlationId(servletRequest);
        Client client = clientService.createClient(request.toCommand(), actor, correlationId);
        ClientResponse response = ClientResponse.from(client);
        URI location = URI.create("/api/v1/clients/" + client.clientId().value());
        return ResponseEntity.created(location).body(response);
    }

    private String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        return value instanceof String string ? string : "unavailable";
    }
}

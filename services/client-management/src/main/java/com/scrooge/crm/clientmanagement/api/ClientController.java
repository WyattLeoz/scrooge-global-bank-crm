package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.ClientActivityPageResponse;
import com.scrooge.crm.clientmanagement.api.dto.ClientActivityResponse;
import com.scrooge.crm.clientmanagement.api.dto.ClientPageResponse;
import com.scrooge.crm.clientmanagement.api.dto.ClientResponse;
import com.scrooge.crm.clientmanagement.api.dto.CreateClientRequest;
import com.scrooge.crm.clientmanagement.api.dto.PageMetadata;
import com.scrooge.crm.clientmanagement.api.dto.ClientDocumentResponse;
import com.scrooge.crm.clientmanagement.api.dto.CreateVerificationLinkResponse;
import com.scrooge.crm.clientmanagement.domain.onboarding.ClientDocument;
import com.scrooge.crm.clientmanagement.domain.onboarding.ClientOnboardingService;
import java.time.Duration;
import com.scrooge.crm.clientmanagement.api.dto.UpdateClientRequest;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientActivitySummary;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientSearchCriteria;
import com.scrooge.crm.clientmanagement.domain.client.ClientService;
import com.scrooge.crm.clientmanagement.domain.client.UpdateClientCommand;
import com.scrooge.crm.clientmanagement.domain.client.VerificationStatus;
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
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/clients")
@Tag(name = "Clients", description = "Agent client-profile lifecycle management")
public class ClientController {

    private final ClientService clientService;
    private final ClientOnboardingService onboardingService;

    public ClientController(ClientService clientService, ClientOnboardingService onboardingService) {
        this.clientService = clientService;
        this.onboardingService = onboardingService;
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

    @GetMapping(path = "/{clientId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "getClient",
        summary = "Retrieve client profile",
        description = "Retrieves a client profile for its owning Agent or a read-only administrator within the legal entity, and atomically records read audit intent.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"}),
        parameters = {
            @Parameter(name = "clientId", in = ParameterIn.PATH, description = "Unique client identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Client profile retrieved successfully",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ClientResponse.class))
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Malformed client ID parameter",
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
            responseCode = "404",
            description = "Client not found, belonging to another owner/entity, or soft-deleted",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "503",
            description = "Downstream authorization dependency unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public ResponseEntity<ClientResponse> getClient(
        @PathVariable("clientId") UUID clientId,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        String correlationId = correlationId(servletRequest);
        Client client = clientService.getClient(clientId, actor, correlationId);
        return ResponseEntity.ok(ClientResponse.from(client));
    }

    @GetMapping(path = "/{clientId}/activity", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "getClientActivity",
        summary = "Retrieve client activity log",
        description = "Retrieves safe client activity audit records for the owning Agent or a read-only administrator within the legal entity. System-only authorization logs and encrypted audit payloads are strictly excluded.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"}),
        parameters = {
            @Parameter(name = "clientId", in = ParameterIn.PATH, description = "Unique client identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "page", in = ParameterIn.QUERY, description = "Zero-based page index", schema = @Schema(type = "integer", defaultValue = "0")),
            @Parameter(name = "size", in = ParameterIn.QUERY, description = "Page size (1-100)", schema = @Schema(type = "integer", defaultValue = "20")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Client activity log retrieved successfully",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ClientActivityPageResponse.class))
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Malformed client ID or pagination parameter",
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
            responseCode = "404",
            description = "Client not found, belonging to another owner/entity, or soft-deleted",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "503",
            description = "Downstream audit store or authorization dependency unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public ResponseEntity<ClientActivityPageResponse> getClientActivity(
        @PathVariable("clientId") UUID clientId,
        @RequestParam(name = "page", defaultValue = "0") int page,
        @RequestParam(name = "size", defaultValue = "20") int size,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be greater than or equal to 0");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("size must be between 1 and 100");
        }
        String correlationId = correlationId(servletRequest);
        Pageable pageable = PageRequest.of(page, size);
        Page<ClientActivitySummary> activityPage = clientService.getClientActivity(clientId, actor, pageable, correlationId);
        List<ClientActivityResponse> items = activityPage.getContent().stream()
            .map(ClientActivityResponse::from)
            .toList();
        PageMetadata pageMetadata = PageMetadata.from(activityPage);
        return ResponseEntity.ok(new ClientActivityPageResponse(items, pageMetadata));
    }

    @PutMapping(path = "/{clientId}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "updateClient",
        summary = "Update client profile",
        description = "Updates client profile attributes for the owning agent with optimistic concurrency control. Enforces entity-scoped contact uniqueness, invalidates approval when the profile changes, and atomically records update audit changes and notifications.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.write"}),
        parameters = {
            @Parameter(name = "clientId", in = ParameterIn.PATH, description = "Unique client identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Client profile updated successfully (or unchanged for normalized no-op)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ClientResponse.class))
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Validation error or malformed request payload",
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
            responseCode = "404",
            description = "Client not found, belonging to another owner/entity, or soft-deleted",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "409",
            description = "Stale record version or resource conflict with existing email/phone",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "503",
            description = "Downstream authorization dependency unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public ResponseEntity<ClientResponse> updateClient(
        @PathVariable("clientId") UUID clientId,
        @Valid @RequestBody UpdateClientRequest request,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        String correlationId = correlationId(servletRequest);
        UpdateClientCommand command = request.toCommand(clientId);
        Client client = clientService.updateClient(command, actor, correlationId);
        return ResponseEntity.ok(ClientResponse.from(client));
    }

    @DeleteMapping(path = "/{clientId}")
    @Operation(
        operationId = "deleteClient",
        summary = "Soft delete client profile",
        description = "Soft deletes an active client profile for the owning agent. Blocks if local account-creation reservations or active accounts exist. Atomically records deletion audit intent and email notification.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.write"}),
        parameters = {
            @Parameter(name = "clientId", in = ParameterIn.PATH, description = "Unique client identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "204",
            description = "Client profile successfully soft-deleted"
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Malformed client ID parameter",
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
            responseCode = "404",
            description = "Client not found, belonging to another owner/entity, or soft-deleted",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "409",
            description = "Client has active account creation reservations or existing non-deleted accounts",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "503",
            description = "Authorization or audit dependency unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public ResponseEntity<Void> deleteClient(
        @PathVariable("clientId") UUID clientId,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        String correlationId = correlationId(servletRequest);
        clientService.deleteClient(clientId, actor, correlationId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "listClients",
        summary = "List and search client profiles",
        description = "Retrieves client profiles within the legal entity: assigned clients for Agents, or all clients for read-only administrators. Supports searching across name, email, and phone, and filtering by lifecycle and verification status. Excludes soft-deleted clients.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"}),
        parameters = {
            @Parameter(name = "search", in = ParameterIn.QUERY, description = "Case-insensitive substring search across client name, email, or phone", schema = @Schema(type = "string", maxLength = 100)),
            @Parameter(name = "lifecycle", in = ParameterIn.QUERY, description = "Filter by client lifecycle state (INACTIVE, ACTIVE)", schema = @Schema(type = "string", allowableValues = {"INACTIVE", "ACTIVE"})),
            @Parameter(name = "verificationStatus", in = ParameterIn.QUERY, description = "Filter by verification status (UNVERIFIED, APPROVED)", schema = @Schema(type = "string", allowableValues = {"UNVERIFIED", "APPROVED"})),
            @Parameter(name = "page", in = ParameterIn.QUERY, description = "Zero-based page index", schema = @Schema(type = "integer", minimum = "0", defaultValue = "0")),
            @Parameter(name = "size", in = ParameterIn.QUERY, description = "Page size (1 to 100)", schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "20")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Paginated client profile list retrieved successfully",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ClientPageResponse.class))
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Malformed query, invalid filter value, or pagination parameter out of bounds",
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
            responseCode = "503",
            description = "Downstream authorization dependency unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public ResponseEntity<ClientPageResponse> listClients(
        @RequestParam(name = "owningAgentId", required = false) UUID owningAgentId,
        @RequestParam(name = "search", required = false) String search,
        @RequestParam(name = "lifecycle", required = false) String lifecycleParam,
        @RequestParam(name = "verificationStatus", required = false) String verificationStatusParam,
        @RequestParam(name = "page", defaultValue = "0") int page,
        @RequestParam(name = "size", defaultValue = "20") int size,
        @AuthenticationPrincipal Actor actor
    ) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be greater than or equal to 0");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("size must be between 1 and 100");
        }

        ClientLifecycle lifecycle = null;
        if (lifecycleParam != null && !lifecycleParam.isBlank()) {
            try {
                lifecycle = ClientLifecycle.valueOf(lifecycleParam.trim().toUpperCase());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Unknown lifecycle: " + lifecycleParam);
            }
            if (lifecycle == ClientLifecycle.DELETED) {
                throw new IllegalArgumentException("Querying soft-deleted clients is not permitted");
            }
        }

        VerificationStatus verificationStatus = null;
        if (verificationStatusParam != null && !verificationStatusParam.isBlank()) {
            try {
                verificationStatus = VerificationStatus.valueOf(verificationStatusParam.trim().toUpperCase());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Unknown verification status: " + verificationStatusParam);
            }
        }

        ClientSearchCriteria criteria = new ClientSearchCriteria(search, lifecycle, verificationStatus, owningAgentId);
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("clientId")));

        Page<Client> clientPage = clientService.searchClients(actor, criteria, pageable);
        List<ClientResponse> items = clientPage.getContent().stream()
            .map(ClientResponse::from)
            .toList();
        PageMetadata metadata = PageMetadata.from(clientPage);

        return ResponseEntity.ok(new ClientPageResponse(items, metadata));
    }

    @PostMapping(path = "/{clientId}/verification-link", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "createVerificationLink",
        summary = "Generate and send onboarding magic link",
        description = "Generates a 48-hour onboarding verification magic link token, sets client status to PENDING_SUBMISSION, dispatches magic link email notification, and audits it as CLIENT_VERIFICATION_LINK_SENT.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.write"})
    )
    public ResponseEntity<CreateVerificationLinkResponse> createVerificationLink(
        @PathVariable("clientId") UUID clientId,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest request
    ) {
        String token = onboardingService.createAndSendMagicLink(clientId, actor, correlationId(request));
        return ResponseEntity.ok(new CreateVerificationLinkResponse(token));
    }

    @PostMapping(path = "/{clientId}/verify", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "verifyClient",
        summary = "Start verifying a client's identity",
        description = "The brief's Verify Client Identity call. It does what POST /verification-link does: sends the client a 48-hour link to upload their identity document and proof of address, sets the client to PENDING_SUBMISSION and audits it as CLIENT_VERIFICATION_LINK_SENT. The uploaded documents are then read and checked automatically; an Agent records a manual review with POST /verification-reviews.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.write"})
    )
    public ResponseEntity<CreateVerificationLinkResponse> verifyClient(
        @PathVariable("clientId") UUID clientId,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest request
    ) {
        return createVerificationLink(clientId, actor, request);
    }

    @GetMapping(path = "/{clientId}/documents", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "getClientDocuments",
        summary = "Get client onboarding documents",
        description = "Returns the list of uploaded onboarding documents for the client with fresh presigned download URLs and check results.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"})
    )
    public ResponseEntity<List<ClientDocumentResponse>> getClientDocuments(
        @PathVariable("clientId") UUID clientId,
        @AuthenticationPrincipal Actor actor
    ) {
        List<ClientDocument> documents = onboardingService.getClientDocuments(clientId, actor);
        List<ClientDocumentResponse> response = documents.stream()
            .map(doc -> new ClientDocumentResponse(
                doc.id(),
                doc.clientId(),
                doc.documentType(),
                doc.filename(),
                doc.mimeType(),
                doc.sizeBytes(),
                doc.status(),
                onboardingService.generatePresignedDownloadUrl(doc.storedS3Key(), Duration.ofHours(1)),
                doc.extractionJson(),
                doc.checkResultsJson(),
                doc.uploadedAt()
            ))
            .toList();
        return ResponseEntity.ok(response);
    }

    private String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        return value instanceof String string ? string : "unavailable";
    }
}

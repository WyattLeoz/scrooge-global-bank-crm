package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.AccountPageResponse;
import com.scrooge.crm.clientmanagement.api.dto.AccountResponse;
import com.scrooge.crm.clientmanagement.api.dto.CreateAccountRequest;
import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountService;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Consolidated Account public API. Reproduces the frozen canonical Account surface under Client
 * Management: the same paths, status codes, pagination, idempotency header, {@code Location}
 * header, and RFC 9457 problem details.
 *
 * <p>Operations are served by the Client Management-owned {@link AccountService} and repositories;
 * they never call a remote Account or Transaction service.
 * The actor is taken from the live User Management decision performed by
 * {@code LiveUserAuthorizationFilter} and never from the request.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Accounts", description = "Bank-account lifecycle management (consolidated)")
public class AccountController {

    static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @PostMapping(path = "/accounts", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "openAccount",
        summary = "Open a bank-account record",
        description = "Requires accounts.write, a fresh User Management decision, Client eligibility, and a lifecycle reservation. Account state, audit intent, notification intent, and a durable reservation-commit command are persisted atomically; retries return the original account.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"accounts.write"}),
        parameters = {
            @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, required = true, description = "Stable caller key for idempotent retries", schema = @Schema(type = "string", maxLength = 128)),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "201",
            description = "Created or safely replayed",
            headers = @Header(name = "Location", description = "URI of the created account", schema = @Schema(type = "string")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AccountResponse.class))
        ),
        @ApiResponse(responseCode = "400", description = "Validation error or malformed request", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Operation forbidden for current role, account status, or entity", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "Client is absent or inaccessible (indistinguishable)"),
        @ApiResponse(responseCode = "409", description = "Idempotency-key conflict"),
        @ApiResponse(responseCode = "503", description = "User or Client Management unavailable; creation is not authorized")
    })
    public ResponseEntity<AccountResponse> openAccount(
        @Valid @RequestBody CreateAccountRequest request,
        @RequestHeader(IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        String operationId = requireIdempotencyKey(idempotencyKey);
        Account account = accountService.create(
            request.toCommand(),
            actor,
            correlationId(servletRequest),
            operationId
        );
        return ResponseEntity.created(URI.create("/api/v1/accounts/" + account.accountId()))
            .body(AccountResponse.from(account));
    }

    @GetMapping(path = "/accounts/{accountId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "getAccount",
        summary = "Get an active bank account (supporting endpoint)",
        description = "Returns a single non-deleted account the caller is authorized to read, and atomically records read audit intent.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"accounts.read"}),
        parameters = {
            @Parameter(name = "accountId", in = ParameterIn.PATH, description = "Unique account identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Account", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AccountResponse.class))),
        @ApiResponse(responseCode = "404", description = "Absent, deleted, or inaccessible")
    })
    public ResponseEntity<AccountResponse> getAccount(
        @PathVariable("accountId") UUID accountId,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        Account account = accountService.get(accountId, actor, correlationId(servletRequest));
        return ResponseEntity.ok(AccountResponse.from(account));
    }

    @DeleteMapping(path = "/accounts/{accountId}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    @Operation(
        operationId = "deleteAccount",
        summary = "Soft-delete an account after dependency checks",
        description = "Soft-deletes an account as a local state transition. Account soft deletion never deletes transaction history and never consults an external transaction-reference provider. Atomically records deletion audit and notification intent.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"accounts.write"}),
        parameters = {
            @Parameter(name = "accountId", in = ParameterIn.PATH, description = "Unique account identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, required = true, description = "Stable caller key for idempotent retries", schema = @Schema(type = "string", maxLength = 128)),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Deleted or previously deleted"),
        @ApiResponse(responseCode = "404", description = "Absent or inaccessible"),
        @ApiResponse(responseCode = "503", description = "Required dependency unavailable; no deletion occurs")
    })
    public ResponseEntity<Void> deleteAccount(
        @PathVariable("accountId") UUID accountId,
        @RequestHeader(IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        String operationId = requireIdempotencyKey(idempotencyKey);
        accountService.delete(accountId, actor, correlationId(servletRequest), operationId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(path = "/clients/{clientId}/accounts", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "listClientAccounts",
        summary = "List active accounts for an authorized client",
        description = "Returns active (non-deleted) accounts for a client the caller is authorized to read, and atomically records collection audit intent with no account identifier.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"accounts.read"}),
        parameters = {
            @Parameter(name = "clientId", in = ParameterIn.PATH, description = "Unique client identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "page", in = ParameterIn.QUERY, description = "Zero-based page index", schema = @Schema(type = "integer", minimum = "0", defaultValue = "0")),
            @Parameter(name = "size", in = ParameterIn.QUERY, description = "Page size (1-100)", schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "20")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Page", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AccountPageResponse.class))),
        @ApiResponse(responseCode = "404", description = "Client absent or inaccessible"),
        @ApiResponse(responseCode = "503", description = "Client Service unavailable")
    })
    public ResponseEntity<AccountPageResponse> listClientAccounts(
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
        Page<Account> result = accountService.list(
            clientId,
            PageRequest.of(page, size),
            actor,
            correlationId(servletRequest)
        );
        List<AccountResponse> items = result.getContent().stream().map(AccountResponse::from).toList();
        return ResponseEntity.ok(new AccountPageResponse(
            items,
            page,
            size,
            result.getTotalElements(),
            result.getTotalPages()
        ));
    }

    private static String requireIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key is required");
        }
        if (idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new IllegalArgumentException("Idempotency-Key must not exceed 128 characters");
        }
        return idempotencyKey;
    }

    private static String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        return value instanceof String string ? string : "unavailable";
    }
}

package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.TransactionPageResponse;
import com.scrooge.crm.clientmanagement.api.dto.TransactionResponse;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionQueryService;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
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
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only transaction history API. Serves exactly three {@code GET} routes matching the frozen
 * forward contract: client history, account history, and transaction detail. No public create,
 * update, or delete operation exists.
 *
 * <p>
 * Transaction reads permit the assigned Agent or an active administrator within the legal entity,
 * after a fresh User Management decision on every request. The actor is taken
 * from the live User Management decision performed by {@code LiveUserAuthorizationFilter}, never
 * from the request. Successful, denied, and dependency-failed reads record durable local audit
 * intent before the response is returned.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Transactions", description = "Read-only imported transaction history")
public class TransactionController {

    private static final String SORT_DESCRIPTION =
        "Sort field and direction. Only occurredAt with asc or desc is supported; default is "
            + "occurredAt,desc. Unsupported fields return 400.";

    private final TransactionQueryService transactionQuery;

    public TransactionController(TransactionQueryService transactionQuery) {
        this.transactionQuery = transactionQuery;
    }

    @GetMapping(path = "/clients/{clientId}/transactions", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "listClientTransactions",
        summary = "List imported transactions for a client",
        description = "Read-only imported transactions for the assigned Agent or an active Admin or Root Admin within the legal entity, after a fresh User Management authorization decision.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"}),
        parameters = {
            @Parameter(name = "clientId", in = ParameterIn.PATH, description = "Unique client identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "page", in = ParameterIn.QUERY, description = "Zero-based transaction page index", schema = @Schema(type = "integer", minimum = "0", defaultValue = "0")),
            @Parameter(name = "size", in = ParameterIn.QUERY, description = "Page size (1 to 100); defaults to 50", schema = @Schema(type = "integer", minimum = "1", maximum = "" + TransactionCollectionRequest.MAX_SIZE, defaultValue = "" + TransactionCollectionRequest.DEFAULT_SIZE)),
            @Parameter(name = "sort", in = ParameterIn.QUERY, description = SORT_DESCRIPTION, schema = @Schema(type = "string", defaultValue = "occurredAt,desc")),
            @Parameter(name = "status", in = ParameterIn.QUERY, description = "Filter by source-owned status", schema = @Schema(implementation = TransactionStatus.class)),
            @Parameter(name = "type", in = ParameterIn.QUERY, description = "Filter by transaction direction", schema = @Schema(implementation = TransactionType.class)),
            @Parameter(name = "from", in = ParameterIn.QUERY, description = "Inclusive ISO 8601 lower bound on occurredAt", schema = @Schema(type = "string", format = "date-time")),
            @Parameter(name = "to", in = ParameterIn.QUERY, description = "Inclusive ISO 8601 upper bound on occurredAt; a to earlier than from returns 400.", schema = @Schema(type = "string", format = "date-time")),
            @Parameter(name = "transactionId", in = ParameterIn.QUERY, description = "Restrict the collection to a single transaction identifier", schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Page of transactions", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = TransactionPageResponse.class))),
        @ApiResponse(responseCode = "400", description = "Invalid range or unsupported sort field", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Operation forbidden for current role, account status, or entity", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "Client is absent or inaccessible (indistinguishable)", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "429", description = "Too many requests against the authorization dependency; retry later", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Authorization or durable local audit capture unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<TransactionPageResponse> listClientTransactions(
        @PathVariable("clientId") UUID clientId,
        @RequestParam(name = "page", defaultValue = "0") int page,
        @RequestParam(name = "size", defaultValue = "" + TransactionCollectionRequest.DEFAULT_SIZE) int size,
        @RequestParam(name = "sort", defaultValue = "occurredAt,desc") String sort,
        @RequestParam(name = "status", required = false) TransactionStatus status,
        @RequestParam(name = "type", required = false) TransactionType type,
        @RequestParam(name = "from", required = false) Instant from,
        @RequestParam(name = "to", required = false) Instant to,
        @RequestParam(name = "transactionId", required = false) UUID transactionId,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        var request = TransactionCollectionRequest.parse(page, size, sort, status, type, from, to, transactionId);
        var result = transactionQuery.listClientTransactions(
            clientId, request.filter(), request.sort(), request.page(), request.size(), actor,
            CorrelationIdFilter.correlationId(servletRequest));
        return ResponseEntity.ok(TransactionPageResponse.from(result));
    }

    @GetMapping(path = "/accounts/{accountId}/transactions", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "listAccountTransactions",
        summary = "List imported transactions for an account",
        description = "Read-only imported transactions for an authorized account, including a soft-deleted "
            + "account whose client remains accessible to the assigned Agent or a read-only administrator.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"}),
        parameters = {
            @Parameter(name = "accountId", in = ParameterIn.PATH, description = "Unique account identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "page", in = ParameterIn.QUERY, description = "Zero-based transaction page index", schema = @Schema(type = "integer", minimum = "0", defaultValue = "0")),
            @Parameter(name = "size", in = ParameterIn.QUERY, description = "Page size (1 to 100); defaults to 50", schema = @Schema(type = "integer", minimum = "1", maximum = "" + TransactionCollectionRequest.MAX_SIZE, defaultValue = "" + TransactionCollectionRequest.DEFAULT_SIZE)),
            @Parameter(name = "sort", in = ParameterIn.QUERY, description = SORT_DESCRIPTION, schema = @Schema(type = "string", defaultValue = "occurredAt,desc")),
            @Parameter(name = "status", in = ParameterIn.QUERY, description = "Filter by source-owned status", schema = @Schema(implementation = TransactionStatus.class)),
            @Parameter(name = "type", in = ParameterIn.QUERY, description = "Filter by transaction direction", schema = @Schema(implementation = TransactionType.class)),
            @Parameter(name = "from", in = ParameterIn.QUERY, description = "Inclusive ISO 8601 lower bound on occurredAt", schema = @Schema(type = "string", format = "date-time")),
            @Parameter(name = "to", in = ParameterIn.QUERY, description = "Inclusive ISO 8601 upper bound on occurredAt; a to earlier than from returns 400.", schema = @Schema(type = "string", format = "date-time")),
            @Parameter(name = "transactionId", in = ParameterIn.QUERY, description = "Restrict the collection to a single transaction identifier", schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Page of transactions", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = TransactionPageResponse.class))),
        @ApiResponse(responseCode = "400", description = "Invalid range or unsupported sort field", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Operation forbidden for current role, account status, or entity", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "Account is absent or inaccessible (indistinguishable)", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "429", description = "Too many requests against the authorization dependency; retry later", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Authorization or durable local audit capture unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<TransactionPageResponse> listAccountTransactions(
        @PathVariable("accountId") UUID accountId,
        @RequestParam(name = "page", defaultValue = "0") int page,
        @RequestParam(name = "size", defaultValue = "" + TransactionCollectionRequest.DEFAULT_SIZE) int size,
        @RequestParam(name = "sort", defaultValue = "occurredAt,desc") String sort,
        @RequestParam(name = "status", required = false) TransactionStatus status,
        @RequestParam(name = "type", required = false) TransactionType type,
        @RequestParam(name = "from", required = false) Instant from,
        @RequestParam(name = "to", required = false) Instant to,
        @RequestParam(name = "transactionId", required = false) UUID transactionId,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        var request = TransactionCollectionRequest.parse(page, size, sort, status, type, from, to, transactionId);
        var result = transactionQuery.listAccountTransactions(
            accountId, request.filter(), request.sort(), request.page(), request.size(), actor,
            CorrelationIdFilter.correlationId(servletRequest));
        return ResponseEntity.ok(TransactionPageResponse.from(result));
    }

    @GetMapping(path = "/transactions/{transactionId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "getTransaction",
        summary = "Retrieve a transaction by CRM identifier",
        description = "Returns the same 404 representation when the transaction is absent or inaccessible.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"})
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Transaction", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = TransactionResponse.class))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Operation forbidden for current role, account status, or entity", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "Transaction is absent or inaccessible (indistinguishable)", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "429", description = "Too many requests against the authorization dependency; retry later", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Authorization or durable local audit capture unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<TransactionResponse> getTransaction(
        @Parameter(name = "transactionId", in = ParameterIn.PATH, description = "Unique transaction identifier", required = true, schema = @Schema(type = "string", format = "uuid"))
        @PathVariable("transactionId") UUID transactionId,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        var transaction = transactionQuery.getTransaction(
            transactionId, actor, CorrelationIdFilter.correlationId(servletRequest));
        return ResponseEntity.ok(TransactionResponse.from(transaction));
    }
}

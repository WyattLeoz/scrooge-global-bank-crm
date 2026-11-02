package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.ImportRejectionPageResponse;
import com.scrooge.crm.clientmanagement.api.dto.ImportRejectionResponse;
import com.scrooge.crm.clientmanagement.api.dto.ImportRunPageResponse;
import com.scrooge.crm.clientmanagement.api.dto.ImportRunResponse;
import com.scrooge.crm.clientmanagement.api.dto.PageMetadata;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRejection;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunQueryService;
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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Transaction import runs and the records they rejected, for Admins. */
@RestController
@RequestMapping("/api/v1/import-runs")
@Tag(name = "Transaction imports", description = "How each import of bank transactions went, for Admins")
public class ImportRunController {

    private final ImportRunQueryService imports;

    public ImportRunController(ImportRunQueryService imports) {
        this.imports = imports;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "listImportRuns",
        summary = "List transaction import runs",
        description = "Newest first, for an Admin in the legal entity. Runs are kept 30 days.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"}),
        parameters = {
            @Parameter(name = "page", in = ParameterIn.QUERY, description = "Zero-based page index", schema = @Schema(type = "integer", defaultValue = "0")),
            @Parameter(name = "size", in = ParameterIn.QUERY, description = "Page size (1-100)", schema = @Schema(type = "integer", defaultValue = "20")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Import runs", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ImportRunPageResponse.class))),
        @ApiResponse(responseCode = "400", description = "Malformed pagination parameter", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Only Admins see import runs", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Downstream authorization dependency unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ImportRunPageResponse list(
        @RequestParam(name = "page", defaultValue = "0") int page,
        @RequestParam(name = "size", defaultValue = "20") int size,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest request
    ) {
        Page<ImportRun> runs = imports.list(actor, pageRequest(page, size), correlationId(request));
        return new ImportRunPageResponse(runs.stream().map(ImportRunResponse::from).toList(), PageMetadata.from(runs));
    }

    @GetMapping(path = "/{runId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "getImportRun",
        summary = "Get one transaction import run",
        description = "Its counts, status, bank file and, when it stopped early or was skipped, why. For an Admin in the legal entity.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"}),
        parameters = {
            @Parameter(name = "runId", in = ParameterIn.PATH, description = "Import run identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "The import run", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ImportRunResponse.class))),
        @ApiResponse(responseCode = "400", description = "Malformed run ID", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Only Admins see import runs", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "No such run in the caller's legal entity, or it was purged", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Downstream authorization dependency unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ImportRunResponse get(
        @PathVariable("runId") UUID runId,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest request
    ) {
        return ImportRunResponse.from(imports.get(runId, actor, correlationId(request)));
    }

    @GetMapping(path = "/{runId}/rejections", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "listImportRejections",
        summary = "List the records an import run rejected",
        description = "Each rejected record's key, line, field and reason, by file line (records without a line last, in the order rejected). For an Admin in the legal entity.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"}),
        parameters = {
            @Parameter(name = "runId", in = ParameterIn.PATH, description = "Import run identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "page", in = ParameterIn.QUERY, description = "Zero-based page index", schema = @Schema(type = "integer", defaultValue = "0")),
            @Parameter(name = "size", in = ParameterIn.QUERY, description = "Page size (1-100)", schema = @Schema(type = "integer", defaultValue = "50")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Rejected records", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ImportRejectionPageResponse.class))),
        @ApiResponse(responseCode = "400", description = "Malformed run ID or pagination parameter", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Only Admins see import runs", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "No such run in the caller's legal entity, or it was purged", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Downstream authorization dependency unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ImportRejectionPageResponse rejections(
        @PathVariable("runId") UUID runId,
        @RequestParam(name = "page", defaultValue = "0") int page,
        @RequestParam(name = "size", defaultValue = "50") int size,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest request
    ) {
        Page<ImportRejection> rejected = imports.rejections(runId, actor, pageRequest(page, size), correlationId(request));
        return new ImportRejectionPageResponse(rejected.stream().map(ImportRejectionResponse::from).toList(),
            PageMetadata.from(rejected));
    }

    private static PageRequest pageRequest(int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("page must be non-negative and size must be between 1 and 100");
        }
        return PageRequest.of(page, size);
    }

    private static String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        return value instanceof String string ? string : "unavailable";
    }
}

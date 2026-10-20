package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.PageMetadata;
import com.scrooge.crm.clientmanagement.api.dto.SubmitVerificationReviewRequest;
import com.scrooge.crm.clientmanagement.api.dto.VerificationReviewPageResponse;
import com.scrooge.crm.clientmanagement.api.dto.VerificationReviewResponse;
import com.scrooge.crm.clientmanagement.domain.client.VerificationReviewService;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.infrastructure.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/clients/{clientId}/verification-reviews")
@Tag(name = "Clients")
@ApiResponses({
    @ApiResponse(responseCode = "400", description = "Invalid review, pagination or idempotency key",
        content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
    @ApiResponse(responseCode = "401", description = "Authentication required or session rejected",
        content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
    @ApiResponse(responseCode = "403", description = "Insufficient scope or Agent authorization",
        content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
    @ApiResponse(responseCode = "404", description = "Client absent, deleted or inaccessible",
        content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
    @ApiResponse(responseCode = "409", description = "Stale profile or conflicting review key, reference or approval",
        content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
    @ApiResponse(responseCode = "503", description = "Required authorization, audit or notification dependency unavailable",
        content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
})
public class VerificationReviewController {
    private final VerificationReviewService reviews;

    public VerificationReviewController(VerificationReviewService reviews) {
        this.reviews = reviews;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "submitVerificationReview", summary = "Record manual review and approve a passing profile",
        description = "Owning Agent attestation to a performed review. Requires a current profile version, non-sensitive evidence reference and explicit findings. Exact idempotent retries return the original receipt, not current client state.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.write"}))
    @ApiResponse(responseCode = "201", description = "Review recorded; a passing review atomically approves the client",
        content = @Content(schema = @Schema(implementation = VerificationReviewResponse.class)))
    @ApiResponse(responseCode = "200", description = "Exact authorized replay of a recorded review",
        content = @Content(schema = @Schema(implementation = VerificationReviewResponse.class)))
    public ResponseEntity<VerificationReviewResponse> submit(
        @PathVariable("clientId") UUID clientId,
        @RequestHeader("Idempotency-Key") UUID idempotencyKey,
        @Valid @RequestBody SubmitVerificationReviewRequest request,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        var submission = reviews.submit(clientId, idempotencyKey, request.toCommand(), actor, correlationId(servletRequest));
        var response = VerificationReviewResponse.from(submission.review());
        return submission.replayed() ? ResponseEntity.ok(response)
            : ResponseEntity.created(URI.create("/api/v1/clients/" + clientId + "/verification-reviews")).body(response);
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listVerificationReviews", summary = "Read authorized manual verification review history",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"}))
    @ApiResponse(responseCode = "200", description = "Newest-first manual review history",
        content = @Content(schema = @Schema(implementation = VerificationReviewPageResponse.class)))
    public VerificationReviewPageResponse history(
        @PathVariable("clientId") UUID clientId,
        @RequestParam(name = "page", defaultValue = "0") int page,
        @RequestParam(name = "size", defaultValue = "20") int size,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("page must be non-negative and size must be between 1 and 100");
        }
        var history = reviews.history(clientId, actor, PageRequest.of(page, size), correlationId(servletRequest));
        return new VerificationReviewPageResponse(history.stream().map(VerificationReviewResponse::from).toList(),
            PageMetadata.from(history));
    }

    private String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        return value instanceof String correlationId ? correlationId : UUID.randomUUID().toString();
    }
}

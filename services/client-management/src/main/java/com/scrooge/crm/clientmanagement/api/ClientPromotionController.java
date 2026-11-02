package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.domain.promotion.AssignmentGuardPort.AssignmentState;
import com.scrooge.crm.clientmanagement.domain.promotion.ClientPromotionService;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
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
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Root-only Agent assignment-block handover, called by User Management with the Root administrator's
 * forwarded sign-in. Client Management independently validates the token, re-checks current Root
 * authorization, and validates the persisted promotion intent before touching the assignment guard.
 *
 * <p>Delegated on purpose: only a staff member's CRM access token from an allowed app client reaches
 * these routes. A machine token, Outreach's included, is refused, so no service can act here on its
 * own word about the user.
 */
@RestController
@RequestMapping("/internal/v1/promotion-transitions")
@Tag(name = "Promotion Transitions", description = "Root-authorized Agent assignment-block handover. "
    + "Only a staff member's CRM access token is accepted (the Root's own, forwarded by User Management); machine tokens are refused.")
public class ClientPromotionController {

    private static final String CORRELATION_ID = "X-Correlation-ID";

    private final ClientPromotionService promotions;

    public ClientPromotionController(ClientPromotionService promotions) {
        this.promotions = promotions;
    }

    @PostMapping("/{transitionId}")
    @Operation(
        operationId = "blockPromotionAssignments",
        summary = "Block new client assignments for the target Agent",
        description = "Establishes or re-reads the per-Agent assignment guard for the transition and reports the remaining non-deleted client count. The forwarded Root bearer and the persisted PENDING, BLOCKED or READY promotion intent are both required.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH),
        parameters = {
            @Parameter(name = CORRELATION_ID, in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Assignment guard established and remaining assignment count reported",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AssignmentState.class))
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Malformed request payload",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Missing, expired or invalid bearer token",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "403",
            description = "The caller is not a current ACTIVE Root administrator",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "409",
            description = "The transition target or the persisted promotion intent does not permit this action",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "503",
            description = "User Management authorization or promotion intent is unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public AssignmentState block(@AuthenticationPrincipal AccessTokenIdentity caller, @PathVariable UUID transitionId,
            @Valid @RequestBody BlockRequest request) {
        return promotions.block(caller, transitionId, request.agentUserId());
    }

    @GetMapping("/{transitionId}")
    @Operation(
        operationId = "getPromotionTransition",
        summary = "Report the persisted assignment block and remaining assignment count",
        description = "Returns only the transition target, whether its assignment block is active, and the remaining non-deleted client count. The forwarded Root bearer is required.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH),
        parameters = {
            @Parameter(name = CORRELATION_ID, in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Assignment block state reported",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AssignmentState.class))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Missing, expired or invalid bearer token",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "403",
            description = "The caller is not a current ACTIVE Root administrator",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "409",
            description = "The handover transition is unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "503",
            description = "User Management authorization is unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public AssignmentState current(@AuthenticationPrincipal AccessTokenIdentity caller, @PathVariable UUID transitionId) {
        return promotions.current(caller, transitionId);
    }

    @PostMapping("/{transitionId}/client-transfers")
    @Operation(
        operationId = "transferPromotionClients",
        summary = "Move the promoted Agent's remaining clients to a receiving Agent",
        description = "Bulk-moves every non-deleted client of the transition's Agent to the receiving Agent in one transaction. The forwarded Root bearer, the persisted TRANSFERRING intent bound to the receiving Agent, and a current active receiving Agent are required for a new move. A matching committed receipt is replayed without moving clients again.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH),
        parameters = {
            @Parameter(name = CORRELATION_ID, in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Clients moved; the source's remaining assignment count is reported",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ClientPromotionService.TransferState.class))
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Malformed request payload",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Missing, expired or invalid bearer token",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "403",
            description = "The caller is not a current ACTIVE Root administrator",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "409",
            description = "The transition, the intent or the receiving Agent does not permit this transfer",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "503",
            description = "User Management authorization or promotion intent is unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public ClientPromotionService.TransferState transfer(@AuthenticationPrincipal AccessTokenIdentity caller,
            @PathVariable UUID transitionId, @Valid @RequestBody TransferRequest body, HttpServletRequest request) {
        return promotions.transfer(caller, transitionId, body.agentUserId(), body.targetAgentId(),
                CorrelationIdFilter.correlationId(request), body.operationId());
    }

    @DeleteMapping("/{transitionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
        operationId = "cancelPromotionTransition",
        summary = "Release the assignment block for a cancelled promotion",
        description = "Releases the per-Agent assignment block. A persisted CANCELLING or CANCELLED promotion intent is required, and a cancelled transition can never reactivate.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH),
        parameters = {
            @Parameter(name = CORRELATION_ID, in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Assignment block released"),
        @ApiResponse(
            responseCode = "400",
            description = "Missing or malformed agentUserId parameter",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Missing, expired or invalid bearer token",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "403",
            description = "The caller is not a current ACTIVE Root administrator",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "409",
            description = "The transition target or the persisted promotion intent does not permit cancellation",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        ),
        @ApiResponse(
            responseCode = "503",
            description = "User Management authorization or promotion intent is unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))
        )
    })
    public void cancel(@AuthenticationPrincipal AccessTokenIdentity caller, @PathVariable UUID transitionId,
            @RequestParam UUID agentUserId) {
        promotions.cancel(caller, transitionId, agentUserId);
    }

    public record BlockRequest(@NotNull UUID agentUserId) {}

    @PostMapping("/{transitionId}/release")
    @Operation(operationId = "releaseCompletedPromotion", summary = "Root-only release of a completed promotion block before demotion",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void release(@AuthenticationPrincipal AccessTokenIdentity caller, @PathVariable UUID transitionId,
            @Valid @RequestBody BlockRequest body) {
        promotions.releaseCompleted(caller, transitionId, body.agentUserId());
    }

    public record TransferRequest(@NotNull UUID agentUserId, @NotNull UUID targetAgentId, @NotNull UUID operationId) {}
}

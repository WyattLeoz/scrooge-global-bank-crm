package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.ReminderListResponse;
import com.scrooge.crm.clientmanagement.api.dto.SetReminderStateRequest;
import com.scrooge.crm.clientmanagement.domain.client.ClientReminderService;
import com.scrooge.crm.clientmanagement.domain.client.ClientReminderState;
import com.scrooge.crm.clientmanagement.domain.client.ReminderStatus;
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
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Agent's reminders. Birthdays, milestone ages and years with the bank are worked out by the
 * client from client records; this API holds note reminders and what the Agent did about each reminder.
 */
@RestController
@Tag(name = "Reminders", description = "The Agent's note reminders and done or snoozed reminders")
public class ClientReminderController {

    private final ClientReminderService reminders;

    public ClientReminderController(ClientReminderService reminders) {
        this.reminders = reminders;
    }

    // Under /clients so the edge routes it here with the rest of Client Management.
    @GetMapping(path = "/api/v1/clients/reminders", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "listReminders",
        summary = "List the Agent's note reminders and reminder states",
        description = "Returns notes on the Agent's own clients with a reminder date in the range (at most 400 days), and the reminders the Agent marked done in the last 400 days or has snoozed. Agents only.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"}),
        parameters = {
            @Parameter(name = "from", in = ParameterIn.QUERY, required = true, description = "First day, inclusive", schema = @Schema(type = "string", format = "date")),
            @Parameter(name = "to", in = ParameterIn.QUERY, required = true, description = "Last day, inclusive", schema = @Schema(type = "string", format = "date"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Reminders", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ReminderListResponse.class))),
        @ApiResponse(responseCode = "400", description = "Invalid range", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Reminders belong to Agents", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Downstream authorization dependency unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<ReminderListResponse> listReminders(
        @RequestParam("from") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam("to") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
        @AuthenticationPrincipal Actor actor
    ) {
        return ResponseEntity.ok(ReminderListResponse.from(reminders.forAgent(actor, from, to)));
    }

    @PutMapping(path = "/api/v1/clients/{clientId}/reminders/{key}", consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "setReminderState",
        summary = "Mark a reminder done, snooze it or open it again",
        description = "For the owning Agent. The key names one reminder occurrence, such as BIRTHDAY:2026-11-05 or NOTE:<note id>. Snoozing needs a day after today. Not audited: it is workflow state, not client data.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.write"}),
        parameters = {
            @Parameter(name = "clientId", in = ParameterIn.PATH, required = true, description = "Unique client identifier", schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "key", in = ParameterIn.PATH, required = true, description = "Reminder key", schema = @Schema(type = "string", example = "BIRTHDAY:2026-11-05"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Stored state, or no body once opened again", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ReminderListResponse.ReminderStateResponse.class))),
        @ApiResponse(responseCode = "400", description = "Unknown reminder key or invalid snooze day", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Reminders belong to Agents", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "Client not found, belonging to another owner/entity, or soft-deleted", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Downstream authorization dependency unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<ReminderListResponse.ReminderStateResponse> setReminderState(
        @PathVariable("clientId") UUID clientId,
        @PathVariable("key") String key,
        @Valid @RequestBody SetReminderStateRequest request,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        ReminderStatus status = switch (request.status()) {
            case DONE -> ReminderStatus.DONE;
            case SNOOZED -> ReminderStatus.SNOOZED;
            case OPEN -> null;
        };
        ClientReminderState state = reminders.set(clientId, key, status, request.snoozedUntil(), actor,
            correlationId(servletRequest));
        if (state == null) {
            return ResponseEntity.ok().build();
        }
        return ResponseEntity.ok(new ReminderListResponse.ReminderStateResponse(state.clientId(), state.reminderKey(),
            state.status().name(), state.snoozedUntil(), state.updatedAt()));
    }

    private static String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        return value instanceof String string ? string : "unavailable";
    }
}

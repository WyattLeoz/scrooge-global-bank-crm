package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.AddClientNoteRequest;
import com.scrooge.crm.clientmanagement.api.dto.ClientNoteListResponse;
import com.scrooge.crm.clientmanagement.api.dto.ClientNoteResponse;
import com.scrooge.crm.clientmanagement.api.dto.UpdateClientNoteRequest;
import com.scrooge.crm.clientmanagement.domain.client.ClientNote;
import com.scrooge.crm.clientmanagement.domain.client.ClientNoteService;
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
import java.net.URI;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * An Agent's notes and pinned facts about a client. The owning Agent writes them; an Admin in the
 * same legal entity reads them. Changes are audited; reading them is covered by the client read.
 */
@RestController
@RequestMapping("/api/v1/clients/{clientId}/notes")
@Tag(name = "Client notes", description = "Agents' notes and pinned facts about a client")
public class ClientNoteController {

    private final ClientNoteService noteService;

    public ClientNoteController(ClientNoteService noteService) {
        this.noteService = noteService;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "listClientNotes",
        summary = "List a client's notes",
        description = "Returns the client's pinned facts first, then its newest notes, at most 200, for the owning Agent or a read-only administrator within the legal entity.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.read"}),
        parameters = {
            @Parameter(name = "clientId", in = ParameterIn.PATH, description = "Unique client identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Notes", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ClientNoteListResponse.class))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Operation forbidden for current role, account status, or entity", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "Client not found, belonging to another owner/entity, or soft-deleted", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Downstream authorization dependency unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<ClientNoteListResponse> listNotes(
        @PathVariable("clientId") UUID clientId,
        @AuthenticationPrincipal Actor actor
    ) {
        return ResponseEntity.ok(new ClientNoteListResponse(
            noteService.list(clientId, actor).stream().map(ClientNoteResponse::from).toList()));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "addClientNote",
        summary = "Add a note or pinned fact",
        description = "Adds a note for the owning Agent. A pinned fact is at most 160 characters and a client has at most 8. Records audit intent with the note text encrypted.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.write"}),
        parameters = {
            @Parameter(name = "clientId", in = ParameterIn.PATH, description = "Unique client identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "Note added", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ClientNoteResponse.class))),
        @ApiResponse(responseCode = "400", description = "Validation error or malformed request payload", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Only the owning Agent writes notes", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "Client not found, belonging to another owner/entity, or soft-deleted", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "409", description = "The client already has 8 pinned facts", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Downstream authorization dependency unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<ClientNoteResponse> addNote(
        @PathVariable("clientId") UUID clientId,
        @Valid @RequestBody AddClientNoteRequest request,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        ClientNote note = noteService.add(request.toCommand(clientId), actor, correlationId(servletRequest));
        return ResponseEntity.created(URI.create("/api/v1/clients/" + clientId + "/notes/" + note.noteId()))
            .body(ClientNoteResponse.from(note));
    }

    @PatchMapping(path = "/{noteId}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        operationId = "updateClientNote",
        summary = "Edit, pin or unpin a note",
        description = "Changes a note's text, kind or pin for the owning Agent, with optimistic concurrency on recordVersion. Records audit intent with the before and after text encrypted.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.write"}),
        parameters = {
            @Parameter(name = "clientId", in = ParameterIn.PATH, description = "Unique client identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "noteId", in = ParameterIn.PATH, description = "Unique note identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Note changed, or unchanged", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ClientNoteResponse.class))),
        @ApiResponse(responseCode = "400", description = "Validation error or malformed request payload", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Only the owning Agent writes notes", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "Client or note not found or inaccessible", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "409", description = "Stale recordVersion, or the client already has 8 pinned facts", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Downstream authorization dependency unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<ClientNoteResponse> updateNote(
        @PathVariable("clientId") UUID clientId,
        @PathVariable("noteId") UUID noteId,
        @Valid @RequestBody UpdateClientNoteRequest request,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        ClientNote note = noteService.update(request.toCommand(clientId, noteId), actor, correlationId(servletRequest));
        return ResponseEntity.ok(ClientNoteResponse.from(note));
    }

    @DeleteMapping(path = "/{noteId}")
    @Operation(
        operationId = "deleteClientNote",
        summary = "Delete a note",
        description = "Soft-deletes a note for the owning Agent and records audit intent with the removed text encrypted.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH, scopes = {"client-management/clients.write"}),
        parameters = {
            @Parameter(name = "clientId", in = ParameterIn.PATH, description = "Unique client identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "noteId", in = ParameterIn.PATH, description = "Unique note identifier", required = true, schema = @Schema(type = "string", format = "uuid")),
            @Parameter(name = "X-Correlation-ID", in = ParameterIn.HEADER, description = "Caller correlation ID", schema = @Schema(type = "string")),
            @Parameter(name = "X-CRM-User-Initiated", in = ParameterIn.HEADER, description = "User initiated request indicator", schema = @Schema(type = "boolean"))
        }
    )
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Note deleted"),
        @ApiResponse(responseCode = "401", description = "Authentication required or session rejected", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "403", description = "Only the owning Agent writes notes", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "404", description = "Client or note not found or inaccessible", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem"))),
        @ApiResponse(responseCode = "503", description = "Downstream authorization dependency unavailable", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<Void> deleteNote(
        @PathVariable("clientId") UUID clientId,
        @PathVariable("noteId") UUID noteId,
        @AuthenticationPrincipal Actor actor,
        HttpServletRequest servletRequest
    ) {
        noteService.delete(clientId, noteId, actor, correlationId(servletRequest));
        return ResponseEntity.noContent().build();
    }

    private static String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        return value instanceof String string ? string : "unavailable";
    }
}

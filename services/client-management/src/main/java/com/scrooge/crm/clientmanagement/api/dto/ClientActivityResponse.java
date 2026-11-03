package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.client.ClientActivitySummary;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(description = "Safe client activity summary record",
    requiredProperties = {"action", "actorId", "clientId", "description", "eventId", "occurredAt", "outcome"})
public record ClientActivityResponse(
    @Schema(description = "Unique audit event identifier", format = "uuid")
    UUID eventId,

    @Schema(description = "Client identifier", format = "uuid")
    UUID clientId,

    @Schema(description = "Actor identifier who performed the activity")
    String actorId,

    @Schema(description = "Activity action performed", example = "CREATE")
    String action,

    @Schema(description = "Activity outcome", example = "SUCCESS")
    String outcome,

    @Schema(description = "Human-readable activity description", example = "Created client profile")
    String description,

    @Schema(description = "ISO 8601 timestamp when activity occurred")
    Instant occurredAt,

    @Schema(description = "Correlation ID of the request")
    String correlationId
) {

    public static ClientActivityResponse from(ClientActivitySummary summary) {
        String description = switch (summary.action()) {
            case CREATE -> "Created client profile";
            case READ -> "Viewed client profile";
            case UPDATE -> "Updated client profile";
            case VERIFY -> "Verified client onboarding";
            case DELETE -> "Soft-deleted client profile";
            case NOTE_ADDED -> "Added a client note";
            case NOTE_UPDATED -> "Edited a client note";
            case NOTE_DELETED -> "Deleted a client note";
            case VERIFICATION_LINK_SENT -> "Sent an identity verification link";
            case REMINDER_COMPLETED -> "Marked a reminder done";
            case REMINDER_SNOOZED -> "Snoozed a reminder";
            case REMINDER_REOPENED -> "Opened a reminder again";
            case ERASE -> "Erased the client's personal data";
        };
        return new ClientActivityResponse(
            summary.eventId(),
            summary.clientId(),
            summary.actorId(),
            summary.action().name(),
            summary.outcome().name(),
            description,
            summary.occurredAt(),
            summary.correlationId()
        );
    }
}

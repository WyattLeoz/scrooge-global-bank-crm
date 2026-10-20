package com.scrooge.crm.clientmanagement.domain.notification;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

public record EmailEvent(
    UUID eventId,
    String deduplicationKey,
    String correlationId,
    String legalEntityId,
    String actorId,
    UUID clientId,
    EmailEventType eventType,
    Instant occurredAt,
    List<EmailRecipient> recipients
) {

    public EmailEvent {
        if (eventId == null || clientId == null || eventType == null || occurredAt == null
            || recipients == null || recipients.isEmpty()) {
            throw new IllegalArgumentException("email event fields are required");
        }
        requireText(deduplicationKey, "deduplication key");
        requireText(correlationId, "correlation ID");
        requireText(legalEntityId, "legal entity ID");
        requireText(actorId, "actor ID");
        recipients = List.copyOf(recipients.stream().collect(Collectors.toMap(
            EmailRecipient::addressFingerprint,
            Function.identity(),
            (first, duplicate) -> first,
            LinkedHashMap::new
        )).values());
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
    }
}

package com.scrooge.crm.clientmanagement.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record Actor(
    String subject,
    String originJti,
    Instant authTime,
    String clientId,
    Set<String> scopes,
    UUID userId,
    String legalEntityId
) {

    public Actor {
        requireText(subject, "Actor subject");
        requireText(originJti, "Actor origin JTI");
        Objects.requireNonNull(authTime, "Actor authentication time is required");
        requireText(clientId, "Actor client ID");
        scopes = Set.copyOf(Objects.requireNonNull(scopes, "Actor scopes are required"));
        Objects.requireNonNull(userId, "Actor user ID is required");
        requireText(legalEntityId, "Actor legal entity ID");
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }
}

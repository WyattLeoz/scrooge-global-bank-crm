package com.scrooge.crm.clientmanagement.domain.security;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public record AccessTokenIdentity(
    String subject,
    String originJti,
    Instant authTime,
    String clientId,
    Set<String> scopes
) {

    public AccessTokenIdentity {
        requireText(subject, "Token subject");
        requireText(originJti, "Token origin JTI");
        Objects.requireNonNull(authTime, "Token authentication time is required");
        requireText(clientId, "Token client ID");
        scopes = Set.copyOf(Objects.requireNonNull(scopes, "Token scopes are required"));
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }
}

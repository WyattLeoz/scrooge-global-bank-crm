package com.scrooge.crm.clientmanagement.domain.security;

import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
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
    String legalEntityId,
    UserRole role
) {

    /** Compatibility for internal Agent callers; HTTP actors always receive the live role. */
    public Actor(String subject, String originJti, Instant authTime, String clientId,
                 Set<String> scopes, UUID userId, String legalEntityId) {
        this(subject, originJti, authTime, clientId, scopes, userId, legalEntityId, UserRole.AGENT);
    }

    public boolean isAdministrator() {
        return role == UserRole.ADMIN || role == UserRole.ROOT_ADMIN;
    }

    public void requireAgent() {
        if (role != UserRole.AGENT) {
            throw new ClientForbiddenException();
        }
    }

    public Actor {
        requireText(subject, "Actor subject");
        requireText(originJti, "Actor origin JTI");
        Objects.requireNonNull(authTime, "Actor authentication time is required");
        requireText(clientId, "Actor client ID");
        scopes = Set.copyOf(Objects.requireNonNull(scopes, "Actor scopes are required"));
        Objects.requireNonNull(userId, "Actor user ID is required");
        Objects.requireNonNull(role, "Actor role is required");
        requireText(legalEntityId, "Actor legal entity ID");
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }
}

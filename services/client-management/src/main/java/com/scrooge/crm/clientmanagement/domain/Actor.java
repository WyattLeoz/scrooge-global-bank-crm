package com.scrooge.crm.clientmanagement.domain;

import java.util.Objects;
import java.util.Set;

public record Actor(String subject, String clientId, Set<String> scopes) {

    public Actor {
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Actor subject is required");
        }
        if (clientId == null || clientId.isBlank()) {
            throw new IllegalArgumentException("Actor client ID is required");
        }
        scopes = Set.copyOf(Objects.requireNonNull(scopes, "Actor scopes are required"));
    }
}

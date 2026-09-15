package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.net.URI;
import java.util.Objects;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("crm.cognito")
public record CognitoProperties(
    URI issuerUri,
    URI jwkSetUri,
    Set<String> allowedClientIds,
    Scopes scopes
) {

    public CognitoProperties {
        Objects.requireNonNull(issuerUri, "Cognito issuer URI is required");
        Objects.requireNonNull(jwkSetUri, "Cognito JWK set URI is required");
        allowedClientIds = Set.copyOf(Objects.requireNonNull(allowedClientIds, "Allowed client IDs are required"));
        if (allowedClientIds.isEmpty() || allowedClientIds.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("At least one non-blank Cognito client ID is required");
        }
        Objects.requireNonNull(scopes, "Cognito scopes are required");
    }

    public record Scopes(String clientsRead, String clientsWrite, String internalAccess) {

        public Scopes {
            requireText(clientsRead, "Clients read scope");
            requireText(clientsWrite, "Clients write scope");
            requireText(internalAccess, "Internal access scope");
        }

        private static void requireText(String value, String name) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(name + " is required");
            }
        }
    }
}

package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.net.URI;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("crm.cognito")
public record CognitoProperties(
    URI issuerUri,
    URI jwkSetUri,
    Set<String> allowedClientIds,
    Scopes scopes
) {

    private static final Pattern COGNITO_HOST = Pattern.compile(
        "^(?:issuer-)?cognito-idp\\.[a-z0-9-]+\\.amazonaws\\.com(?:\\.cn)?$"
    );
    private static final Pattern USER_POOL_PATH = Pattern.compile("^/[a-z0-9-]+_[A-Za-z0-9]+$");

    public CognitoProperties {
        Objects.requireNonNull(issuerUri, "Cognito issuer URI is required");
        Objects.requireNonNull(jwkSetUri, "Cognito JWK set URI is required");
        validateIssuer(issuerUri);
        URI expectedJwkSetUri = URI.create(issuerUri + "/.well-known/jwks.json");
        if (!expectedJwkSetUri.equals(jwkSetUri)) {
            throw new IllegalArgumentException(
                "Cognito JWK set URI must be the configured issuer URI followed by /.well-known/jwks.json"
            );
        }
        allowedClientIds = Set.copyOf(Objects.requireNonNull(allowedClientIds, "Allowed client IDs are required"));
        if (allowedClientIds.isEmpty() || allowedClientIds.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("At least one non-blank Cognito client ID is required");
        }
        Objects.requireNonNull(scopes, "Cognito scopes are required");
    }

    private static void validateIssuer(URI issuerUri) {
        boolean localIssuer = java.util.Arrays.asList(System.getProperty("spring.profiles.active", "").split(","))
            .contains("local-test")
            && "true".equals(System.getProperty("crm.local-test"))
            && "http".equalsIgnoreCase(issuerUri.getScheme())
            && "localhost".equalsIgnoreCase(issuerUri.getHost())
            && issuerUri.getPort() > 0
            && (issuerUri.getPath().isEmpty() || "/".equals(issuerUri.getPath()))
            && issuerUri.getUserInfo() == null
            && issuerUri.getQuery() == null
            && issuerUri.getFragment() == null;
        if (localIssuer) {
            return;
        }
        if (!issuerUri.isAbsolute()
            || !"https".equalsIgnoreCase(issuerUri.getScheme())
            || issuerUri.getHost() == null
            || !COGNITO_HOST.matcher(issuerUri.getHost()).matches()
            || issuerUri.getPort() != -1
            || issuerUri.getUserInfo() != null
            || issuerUri.getQuery() != null
            || issuerUri.getFragment() != null
            || !USER_POOL_PATH.matcher(issuerUri.getPath()).matches()) {
            throw new IllegalArgumentException("Cognito issuer URI must be an HTTPS AWS Cognito user-pool issuer");
        }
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

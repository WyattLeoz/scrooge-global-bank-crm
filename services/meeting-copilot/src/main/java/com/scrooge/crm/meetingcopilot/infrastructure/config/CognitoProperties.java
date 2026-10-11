package com.scrooge.crm.meetingcopilot.infrastructure.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed binding for {@code crm.copilot.cognito.*} - the Cognito user pool
 * whose access tokens this service accepts. Same three values the other CRM
 * services take ({@code CRM_COGNITO_ISSUER_URI}, {@code CRM_COGNITO_JWK_SET_URI},
 * {@code CRM_COGNITO_ALLOWED_CLIENT_IDS}), so one pool serves them all. Only
 * identifiers and URLs: no secret is configured here.
 *
 * <p>Required at startup on purpose: without them no caller can be
 * authenticated, and a service that silently starts unauthenticated is worse
 * than one that refuses to start.
 */
@ConfigurationProperties("crm.copilot.cognito")
public record CognitoProperties(String issuerUri, String jwkSetUri, List<String> allowedClientIds) {

    public CognitoProperties {
        requireText(issuerUri, "crm.copilot.cognito.issuer-uri");
        requireText(jwkSetUri, "crm.copilot.cognito.jwk-set-uri");
        UrlPolicy.requireHttpsUnlessLoopback(issuerUri, "crm.copilot.cognito.issuer-uri");
        UrlPolicy.requireHttpsUnlessLoopback(jwkSetUri, "crm.copilot.cognito.jwk-set-uri");
        if (allowedClientIds == null || allowedClientIds.isEmpty() || allowedClientIds.stream().anyMatch(String::isBlank)) {
            throw new IllegalStateException("crm.copilot.cognito.allowed-client-ids must name at least one app client");
        }
        allowedClientIds = List.copyOf(allowedClientIds);
    }

    private static void requireText(String value, String key) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(key + " must be set");
        }
    }
}

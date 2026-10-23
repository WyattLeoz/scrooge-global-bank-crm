package com.scrooge.crm.engagementoutreach.infrastructure.config;

import java.net.URI;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code crm.outreach.security}: the Cognito user pool whose access tokens are accepted, and the
 * scopes that gate reads and writes. Identifiers and URLs only; no secret.
 */
@ConfigurationProperties("crm.outreach.security")
public record SecurityProperties(
        String issuerUri,
        String jwkSetUri,
        List<String> allowedClientIds,
        @DefaultValue("engagement-outreach/outreach.read") String readScope,
        @DefaultValue("engagement-outreach/outreach.write") String writeScope) {

    public SecurityProperties {
        requireUrl(issuerUri, "crm.outreach.security.issuer-uri");
        requireUrl(jwkSetUri, "crm.outreach.security.jwk-set-uri");
        if (allowedClientIds == null || allowedClientIds.isEmpty()
                || allowedClientIds.stream().anyMatch(id -> id == null || id.isBlank())) {
            throw new IllegalStateException("crm.outreach.security.allowed-client-ids must name at least one app client");
        }
        allowedClientIds = List.copyOf(allowedClientIds);
        if (readScope.isBlank() || writeScope.isBlank()) {
            throw new IllegalStateException("crm.outreach.security read and write scopes must not be blank");
        }
    }

    /** HTTPS, except on loopback for the local token stand-in. */
    private static void requireUrl(String value, String key) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(key + " must be set");
        }
        URI uri = URI.create(value);
        boolean loopback = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost());
        if (!"https".equals(uri.getScheme()) && !(loopback && "http".equals(uri.getScheme()))) {
            throw new IllegalStateException(key + " must use https (http is allowed only on loopback)");
        }
    }
}

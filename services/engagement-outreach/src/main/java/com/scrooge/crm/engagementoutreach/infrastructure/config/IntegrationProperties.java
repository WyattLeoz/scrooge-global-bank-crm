package com.scrooge.crm.engagementoutreach.infrastructure.config;

import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code crm.outreach.integration}: how integrated mode reaches User and Client Management. Bound
 * in every mode but only read in integrated mode, where {@link #requireComplete()} stops startup
 * if anything is missing. There are no defaults for addresses or credentials.
 *
 * @param clientId / clientSecret this service's Cognito machine client (client credentials)
 * @param auditKeyId / auditKey AES-256 key (base64) that encrypts audit payloads for the shared audit store
 * @param caseManagementBaseUrl Smart Case Desk, for the Follow-ups board's cases; optional, and when blank the board
 *     names cases as unavailable
 */
@ConfigurationProperties("crm.outreach.integration")
public record IntegrationProperties(
        String userManagementBaseUrl,
        String clientManagementBaseUrl,
        String tokenUri,
        String clientId,
        String clientSecret,
        String legalEntityId,
        String auditKeyId,
        String auditKey,
        @DefaultValue("user-management/authorization.check") String authorizationScope,
        @DefaultValue("user-management/audit-events.write") String auditScope,
        @DefaultValue("client-management/internal.access") String clientAccessScope,
        @DefaultValue List<String> allowedPrivateHttpOrigins,
        String caseManagementBaseUrl) {

    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public IntegrationProperties {
        allowedPrivateHttpOrigins = allowedPrivateHttpOrigins == null ? List.of() : List.copyOf(allowedPrivateHttpOrigins);
    }

    /** Preserve existing local integrations; private HTTP is opt-in. */
    public IntegrationProperties(String userManagementBaseUrl, String clientManagementBaseUrl, String tokenUri,
            String clientId, String clientSecret, String legalEntityId, String auditKeyId, String auditKey,
            String authorizationScope, String auditScope, String clientAccessScope) {
        this(userManagementBaseUrl, clientManagementBaseUrl, tokenUri, clientId, clientSecret, legalEntityId,
                auditKeyId, auditKey, authorizationScope, auditScope, clientAccessScope, List.of(), null);
    }

    /** The services this one may reach over plain HTTP inside the VPC, when a deployment opts in. */
    static final List<String> PRIVATE_HTTP_ORIGINS = List.of("http://user-management.crm.local:8080",
            "http://client-management.crm.local:8080", "http://client-request-case-management.crm.local:8080");

    /** Fails with every missing or malformed setting named, so a misconfigured deployment can't start. */
    public IntegrationProperties requireComplete() {
        List<String> problems = new ArrayList<>();
        for (String origin : allowedPrivateHttpOrigins) {
            if (!PRIVATE_HTTP_ORIGINS.contains(origin)) {
                problems.add("allowed-private-http-origins contains an unsupported service origin");
            }
        }
        url(userManagementBaseUrl, "user-management-base-url", true, problems);
        url(clientManagementBaseUrl, "client-management-base-url", true, problems);
        if (caseManagementBaseUrl != null && !caseManagementBaseUrl.isBlank()) {
            url(caseManagementBaseUrl, "case-management-base-url", true, problems);
        }
        url(tokenUri, "token-uri", false, problems);
        text(clientId, "client-id", problems);
        text(clientSecret, "client-secret", problems);
        text(legalEntityId, "legal-entity-id", problems);
        text(auditKeyId, "audit-key-id", problems);
        if (text(auditKey, "audit-key", problems)) {
            try {
                if (Base64.getDecoder().decode(auditKey).length != 32) {
                    problems.add("audit-key must be 32 bytes (AES-256), base64-encoded");
                }
            } catch (IllegalArgumentException e) {
                problems.add("audit-key must be base64");
            }
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("crm.outreach.mode=integrated needs crm.outreach.integration settings: "
                    + String.join("; ", problems));
        }
        return this;
    }

    private static boolean text(String value, String key, List<String> problems) {
        if (value == null || value.isBlank()) {
            problems.add(key + " is required");
            return false;
        }
        return true;
    }

    /** HTTPS or local stand-ins; only dependency origins can explicitly opt into private HTTP. */
    private void url(String value, String key, boolean dependency, List<String> problems) {
        if (!text(value, key, problems)) {
            return;
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            problems.add(key + " is not a URL");
            return;
        }
        boolean loopback = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost());
        boolean privateHttp = dependency && allowedPrivateHttpOrigins.contains(value)
                && uri.getUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null;
        if (uri.getHost() == null || uri.getUserInfo() != null ||
                (!"https".equals(uri.getScheme()) && !(loopback && "http".equals(uri.getScheme())) && !privateHttp)) {
            problems.add(key + " must use https (http only on loopback)");
        }
    }
}

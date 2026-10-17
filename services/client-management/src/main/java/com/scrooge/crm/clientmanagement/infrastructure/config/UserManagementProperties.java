package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("crm.user-management")
public record UserManagementProperties(
    URI baseUrl,
    Duration timeout,
    String legalEntityId,
    URI allowedPrivateHttpBaseUrl
) {

    private static final Duration MAXIMUM_TIMEOUT = Duration.ofMillis(250);

    public UserManagementProperties {
        if (baseUrl == null || !baseUrl.isAbsolute() || baseUrl.getHost() == null
            || baseUrl.getUserInfo() != null || baseUrl.getQuery() != null || baseUrl.getFragment() != null
            || !("https".equalsIgnoreCase(baseUrl.getScheme()) || isLoopbackHttp(baseUrl)
                || ("http".equalsIgnoreCase(baseUrl.getScheme()) && baseUrl.equals(allowedPrivateHttpBaseUrl)))
            || (baseUrl.getPath() != null && !baseUrl.getPath().isBlank() && !"/".equals(baseUrl.getPath()))) {
            throw new IllegalArgumentException(
                "User Management base URL must be HTTPS, loopback HTTP, or the explicitly allowed private HTTP URL without a path");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative() || timeout.compareTo(MAXIMUM_TIMEOUT) > 0) {
            throw new IllegalArgumentException("User Management timeout must be between 1 ms and 250 ms");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("Legal entity ID is required");
        }
    }

    private static boolean isLoopbackHttp(URI uri) {
        return "http".equalsIgnoreCase(uri.getScheme())
            && ("localhost".equalsIgnoreCase(uri.getHost())
                || "127.0.0.1".equals(uri.getHost())
                || "::1".equals(uri.getHost()));
    }
}

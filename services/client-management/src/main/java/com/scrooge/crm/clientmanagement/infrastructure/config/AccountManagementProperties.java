package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("crm.account-management")
public record AccountManagementProperties(
    URI baseUrl,
    Duration timeout
) {

    private static final Duration MAXIMUM_TIMEOUT = Duration.ofMillis(250);

    public AccountManagementProperties {
        if (baseUrl == null || !baseUrl.isAbsolute() || baseUrl.getHost() == null
            || baseUrl.getUserInfo() != null || baseUrl.getQuery() != null || baseUrl.getFragment() != null
            || !("https".equalsIgnoreCase(baseUrl.getScheme()) || isLoopbackHttp(baseUrl))
            || (baseUrl.getPath() != null && !baseUrl.getPath().isBlank() && !"/".equals(baseUrl.getPath()))) {
            throw new IllegalArgumentException("Account Management base URL must be HTTPS or loopback HTTP without a path");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative() || timeout.compareTo(MAXIMUM_TIMEOUT) > 0) {
            throw new IllegalArgumentException("Account Management timeout must be between 1 ms and 250 ms");
        }
    }

    private static boolean isLoopbackHttp(URI uri) {
        return "http".equalsIgnoreCase(uri.getScheme())
            && ("localhost".equalsIgnoreCase(uri.getHost())
                || "127.0.0.1".equals(uri.getHost())
                || "::1".equals(uri.getHost()));
    }
}

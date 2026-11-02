package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Trusted configuration for the external core-banking change stream. The base URL, legal entity, and
 * source system come from deployment configuration only; they are never supplied by a request. The
 * OAuth client credentials themselves live in {@code spring.security.oauth2.client.registration}
 * and are stored in AWS Secrets Manager at runtime. Bound only when transactions are imported from
 * the change stream ({@code crm.transaction-import.source=api}), so a service importing bank files
 * starts without {@code CRM_CORE_BANKING_BASE_URL}.
 */
@ConditionalOnProperty(name = TransactionImportSource.PROPERTY, havingValue = TransactionImportSource.API)
@ConfigurationProperties("crm.core-banking")
public record CoreBankingProperties(
    URI baseUrl,
    Duration timeout,
    String legalEntityId,
    String sourceSystem,
    int pageSize,
    int maxPageSize,
    Integer maxPagesPerRun,
    URI allowedPrivateHttpBaseUrl
) {

    private static final int DEFAULT_PAGE_SIZE = 100;
    private static final int DEFAULT_MAX_PAGE_SIZE = 500;
    private static final int DEFAULT_MAX_PAGES_PER_RUN = 200;

    /** Strict form with no private HTTP exception, as used outside the shared dev environment. */
    public CoreBankingProperties(
        URI baseUrl, Duration timeout, String legalEntityId, String sourceSystem, int pageSize,
        int maxPageSize, Integer maxPagesPerRun
    ) {
        this(baseUrl, timeout, legalEntityId, sourceSystem, pageSize, maxPageSize, maxPagesPerRun, null);
    }

    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public CoreBankingProperties {
        if (baseUrl == null || !baseUrl.isAbsolute() || baseUrl.getHost() == null
            || baseUrl.getUserInfo() != null || baseUrl.getQuery() != null || baseUrl.getFragment() != null
            || !("https".equalsIgnoreCase(baseUrl.getScheme()) || isLoopbackHttp(baseUrl)
                || ("http".equalsIgnoreCase(baseUrl.getScheme()) && baseUrl.equals(allowedPrivateHttpBaseUrl)))
            || (baseUrl.getPath() != null && !baseUrl.getPath().isBlank() && !"/".equals(baseUrl.getPath()))) {
            throw new IllegalArgumentException(
                "Core banking base URL must be HTTPS, loopback HTTP, or the explicitly allowed private HTTP URL without a path");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("Core banking timeout must be a positive duration");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("Core banking legal entity ID is required");
        }
        if (sourceSystem == null || sourceSystem.isBlank()) {
            throw new IllegalArgumentException("Core banking source system is required");
        }
        if (maxPageSize <= 0) {
            maxPageSize = DEFAULT_MAX_PAGE_SIZE;
        }
        if (pageSize <= 0) {
            pageSize = Math.min(DEFAULT_PAGE_SIZE, maxPageSize);
        }
        if (pageSize > maxPageSize) {
            throw new IllegalArgumentException("Core banking page size must not exceed the maximum page size");
        }
        if (maxPagesPerRun == null || maxPagesPerRun <= 0) {
            maxPagesPerRun = DEFAULT_MAX_PAGES_PER_RUN;
        }
    }

    private static boolean isLoopbackHttp(URI uri) {
        return "http".equalsIgnoreCase(uri.getScheme())
            && ("localhost".equalsIgnoreCase(uri.getHost())
                || "127.0.0.1".equals(uri.getHost())
                || "::1".equals(uri.getHost()));
    }
}

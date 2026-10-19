package com.scrooge.crm.clientrequest.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code crm.client-request.documents.*}: {@code provider} is {@code textract} or {@code none} (the default). */
@ConfigurationProperties("crm.client-request.documents")
public record DocumentReadingProperties(String provider, String region, Long maxBytes) {

    public DocumentReadingProperties {
        provider = provider == null || provider.isBlank() ? "none" : provider.strip().toLowerCase(java.util.Locale.ROOT);
        if (!provider.equals("textract") && !provider.equals("none")) {
            throw new IllegalStateException("crm.client-request.documents.provider must be textract or none");
        }
        maxBytes = maxBytes == null ? 5L * 1024 * 1024 : maxBytes;
    }

    public boolean usesTextract() {
        return provider.equals("textract");
    }
}

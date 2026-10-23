package com.scrooge.crm.clientrequest.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code crm.client-request.documents.*}: {@code provider} is {@code bedrock} (a model reads each attachment) or
 * {@code none} (the default: attachments are not read).
 */
@ConfigurationProperties("crm.client-request.documents")
public record DocumentReadingProperties(String provider, String region, String modelId, Integer timeoutSeconds) {

    public DocumentReadingProperties {
        provider = provider == null || provider.isBlank() ? "none" : provider.strip().toLowerCase(java.util.Locale.ROOT);
        if (!provider.equals("bedrock") && !provider.equals("none")) {
            throw new IllegalStateException("crm.client-request.documents.provider must be bedrock or none");
        }
        modelId = modelId == null || modelId.isBlank() ? "apac.amazon.nova-pro-v1:0" : modelId.strip();
        timeoutSeconds = timeoutSeconds == null ? 60 : timeoutSeconds;
    }

    public boolean usesBedrock() {
        return provider.equals("bedrock");
    }
}

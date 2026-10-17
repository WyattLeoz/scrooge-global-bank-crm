package com.scrooge.crm.clientrequest.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code crm.client-request.classification.*}. {@code provider} is {@code bedrock} or {@code keywords}.
 * With Bedrock, any model the Converse API serves works: changing model is changing {@code model-id}.
 */
@ConfigurationProperties("crm.client-request.classification")
public record ClassificationProperties(String provider, String modelId, String region, Integer timeoutSeconds) {

    public ClassificationProperties {
        provider = provider == null || provider.isBlank() ? "keywords" : provider.strip().toLowerCase(java.util.Locale.ROOT);
        if (!provider.equals("bedrock") && !provider.equals("keywords")) {
            throw new IllegalStateException("crm.client-request.classification.provider must be bedrock or keywords");
        }
        if (provider.equals("bedrock") && (modelId == null || modelId.isBlank())) {
            throw new IllegalStateException("crm.client-request.classification.model-id is required for bedrock");
        }
        timeoutSeconds = timeoutSeconds == null ? 20 : timeoutSeconds;
    }

    public boolean usesBedrock() {
        return provider.equals("bedrock");
    }
}

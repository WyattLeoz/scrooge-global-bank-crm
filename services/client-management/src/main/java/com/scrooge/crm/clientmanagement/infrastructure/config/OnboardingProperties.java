package com.scrooge.crm.clientmanagement.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "crm.onboarding")
public record OnboardingProperties(
    String provider,
    String region,
    String endpointUrl,
    String bucket,
    String readsQueueUrl,
    String readingsQueueUrl
) {

    public OnboardingProperties {
        provider = provider == null || provider.isBlank() ? "aws" : provider.strip();
        region = region == null || region.isBlank() ? "ap-southeast-1" : region.strip();
        bucket = bucket == null ? "" : bucket.strip();
        readsQueueUrl = readsQueueUrl == null ? "" : readsQueueUrl.strip();
        readingsQueueUrl = readingsQueueUrl == null ? "" : readingsQueueUrl.strip();
        endpointUrl = endpointUrl == null ? "" : endpointUrl.strip();
    }

    public boolean isAwsConfigured() {
        return !bucket.isBlank() && !readsQueueUrl.isBlank() && !readingsQueueUrl.isBlank();
    }
}

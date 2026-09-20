package com.scrooge.crm.usermanagement.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Location of the process-cached HMAC secret; the secret value is never configuration. */
@ConfigurationProperties("crm.verification")
public record VerificationProperties(String secretId, String region) {
    public VerificationProperties {
        if (secretId == null || secretId.isBlank() || region == null || region.isBlank()) {
            throw new IllegalArgumentException("crm.verification.secret-id and crm.verification.region must be set");
        }
    }
}

package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.util.Base64;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("crm.crypto")
public record CryptoProperties(String keyId, String secretKey) {

    private static final String DEFAULT_KEY_ID = "local-client-key";
    // Synthetic local 256-bit AES key for non-production environments.
    private static final String DEFAULT_SECRET_KEY =
        Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    public CryptoProperties {
        if (keyId == null || keyId.isBlank()) {
            keyId = DEFAULT_KEY_ID;
        }
        if (secretKey == null || secretKey.isBlank()) {
            secretKey = DEFAULT_SECRET_KEY;
        }
    }
}

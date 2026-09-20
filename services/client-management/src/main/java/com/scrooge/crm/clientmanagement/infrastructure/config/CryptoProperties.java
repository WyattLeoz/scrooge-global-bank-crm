package com.scrooge.crm.clientmanagement.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("crm.crypto")
public record CryptoProperties(String keyId, String secretKey) {

    public CryptoProperties {
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalArgumentException("crm.crypto.key-id is required");
        }
        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalArgumentException("crm.crypto.secret-key is required");
        }
    }
}

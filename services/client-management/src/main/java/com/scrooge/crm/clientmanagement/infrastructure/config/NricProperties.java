package com.scrooge.crm.clientmanagement.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The NRIC/FIN index key: base64 of 32 random bytes, like {@code crm.crypto.secret-key}, from the
 * {@code client-nric-index} runtime secret ({@code CRM_NRIC_INDEX_KEY}). It is separate from the
 * encryption key so the two rotate independently, and because without it the small NRIC space makes
 * the stored hashes trivial to reverse.
 */
@ConfigurationProperties("crm.nric")
public record NricProperties(String indexKey) {

    public NricProperties {
        if (indexKey == null || indexKey.isBlank()) {
            throw new IllegalArgumentException("crm.nric.index-key is required");
        }
    }

    @Override
    public String toString() {
        return "NricProperties[indexKey=<redacted>]";
    }
}

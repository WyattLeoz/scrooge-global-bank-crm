package com.scrooge.crm.meetingcopilot.domain.connector;

import java.util.Objects;

/**
 * Encryption of the secrets this module stores (refresh tokens, PKCE verifiers). A port so where the key
 * comes from is a deployment matter: an environment variable locally, a secrets manager in AWS, with no
 * change to the code that uses it. The key id travels with every ciphertext so a key can be rotated.
 */
public interface CredentialCipherPort {

    Encrypted encrypt(String plaintext);

    /** @throws IllegalStateException if the ciphertext was tampered with, or was sealed with a key this deployment does not hold */
    String decrypt(String ciphertext, String keyId);

    record Encrypted(String ciphertext, String keyId) {

        public Encrypted {
            Objects.requireNonNull(ciphertext, "ciphertext");
            Objects.requireNonNull(keyId, "keyId");
        }
    }
}

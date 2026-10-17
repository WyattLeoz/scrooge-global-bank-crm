package com.scrooge.crm.clientrequest.domain.mailbox;

/** Seals secrets kept at rest (refresh tokens, PKCE verifiers). */
public interface CredentialCipherPort {

    /** False when no encryption key is configured; nothing secret can then be stored. */
    boolean isConfigured();

    Encrypted encrypt(String plaintext);

    String decrypt(String ciphertext, String keyId);

    record Encrypted(String ciphertext, String keyId) {
    }
}

package com.scrooge.crm.clientmanagement.domain.shared;

import java.nio.charset.StandardCharsets;

public interface PayloadEncryptionPort {

    EncryptedPayload encrypt(byte[] plaintext);

    /**
     * Encrypts with additional authenticated data: the ciphertext only decrypts with the same AAD, so it
     * cannot be copied to another record and read there.
     */
    EncryptedPayload encrypt(byte[] plaintext, byte[] aad);

    default EncryptedPayload encrypt(String plaintext) {
        if (plaintext == null) {
            throw new IllegalArgumentException("plaintext is required");
        }
        return encrypt(plaintext.getBytes(StandardCharsets.UTF_8));
    }

    byte[] decryptBytes(EncryptedPayload payload);

    /** Decrypts a payload encrypted with {@link #encrypt(byte[], byte[])}; fails when the AAD differs. */
    byte[] decryptBytes(EncryptedPayload payload, byte[] aad);

    default String decrypt(EncryptedPayload payload) {
        if (payload == null) {
            throw new IllegalArgumentException("payload is required");
        }
        return new String(decryptBytes(payload), StandardCharsets.UTF_8);
    }
}

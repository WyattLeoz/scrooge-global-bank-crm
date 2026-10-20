package com.scrooge.crm.clientmanagement.domain.shared;

import java.nio.charset.StandardCharsets;

public interface PayloadEncryptionPort {

    EncryptedPayload encrypt(byte[] plaintext);

    default EncryptedPayload encrypt(String plaintext) {
        if (plaintext == null) {
            throw new IllegalArgumentException("plaintext is required");
        }
        return encrypt(plaintext.getBytes(StandardCharsets.UTF_8));
    }

    byte[] decryptBytes(EncryptedPayload payload);

    default String decrypt(EncryptedPayload payload) {
        if (payload == null) {
            throw new IllegalArgumentException("payload is required");
        }
        return new String(decryptBytes(payload), StandardCharsets.UTF_8);
    }
}

package com.scrooge.crm.clientmanagement.domain;

import java.nio.charset.StandardCharsets;

public interface PayloadEncryptionPort {

    EncryptedPayload encrypt(byte[] plaintext);

    default EncryptedPayload encrypt(String plaintext) {
        if (plaintext == null) {
            throw new IllegalArgumentException("plaintext is required");
        }
        return encrypt(plaintext.getBytes(StandardCharsets.UTF_8));
    }
}

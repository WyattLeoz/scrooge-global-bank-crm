package com.scrooge.crm.clientmanagement.domain.shared;

public record EncryptedPayload(String keyId, byte[] ciphertext) {

    public EncryptedPayload {
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalArgumentException("encryption key ID is required");
        }
        if (ciphertext == null || ciphertext.length == 0) {
            throw new IllegalArgumentException("encrypted payload is required");
        }
        ciphertext = ciphertext.clone();
    }

    @Override
    public byte[] ciphertext() {
        return ciphertext.clone();
    }
}

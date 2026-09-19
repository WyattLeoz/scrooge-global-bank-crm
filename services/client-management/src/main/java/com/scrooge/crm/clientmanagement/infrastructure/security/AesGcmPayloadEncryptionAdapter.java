package com.scrooge.crm.clientmanagement.infrastructure.security;

import com.scrooge.crm.clientmanagement.domain.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.PayloadEncryptionPort;
import com.scrooge.crm.clientmanagement.infrastructure.config.CryptoProperties;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

@Component
public class AesGcmPayloadEncryptionAdapter implements PayloadEncryptionPort {

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH_BYTES = 12;
    private static final int GCM_TAG_LENGTH_BITS = 128;

    private final String keyId;
    private final SecretKey secretKey;
    private final SecureRandom secureRandom;

    public AesGcmPayloadEncryptionAdapter(CryptoProperties properties) {
        this.keyId = properties.keyId();
        byte[] keyBytes = Base64.getDecoder().decode(properties.secretKey());
        if (keyBytes.length != 16 && keyBytes.length != 24 && keyBytes.length != 32) {
            throw new IllegalArgumentException("AES key must be 128, 192, or 256 bits");
        }
        this.secretKey = new SecretKeySpec(keyBytes, "AES");
        this.secureRandom = new SecureRandom();
    }

    @Override
    public EncryptedPayload encrypt(byte[] plaintext) {
        if (plaintext == null || plaintext.length == 0) {
            throw new IllegalArgumentException("plaintext is required");
        }
        try {
            byte[] iv = new byte[GCM_IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext);

            byte[] combined = ByteBuffer.allocate(iv.length + encrypted.length)
                .put(iv)
                .put(encrypted)
                .array();

            return new EncryptedPayload(keyId, combined);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Payload encryption failed", exception);
        }
    }

    @Override
    public byte[] decryptBytes(EncryptedPayload payload) {
        if (payload == null || payload.ciphertext() == null || payload.ciphertext().length == 0) {
            throw new IllegalArgumentException("encrypted payload is required");
        }
        if (!keyId.equals(payload.keyId())) {
            throw new IllegalArgumentException("Unknown encryption key ID: " + payload.keyId());
        }
        byte[] ciphertext = payload.ciphertext();
        if (ciphertext.length < GCM_IV_LENGTH_BYTES + (GCM_TAG_LENGTH_BITS / 8)) {
            throw new IllegalArgumentException("Ciphertext is too short");
        }
        try {
            byte[] iv = new byte[GCM_IV_LENGTH_BYTES];
            System.arraycopy(ciphertext, 0, iv, 0, GCM_IV_LENGTH_BYTES);
            int cipherBytesLen = ciphertext.length - GCM_IV_LENGTH_BYTES;
            byte[] cipherBytes = new byte[cipherBytesLen];
            System.arraycopy(ciphertext, GCM_IV_LENGTH_BYTES, cipherBytes, 0, cipherBytesLen);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            return cipher.doFinal(cipherBytes);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Payload decryption failed", exception);
        }
    }
}

package com.scrooge.crm.clientrequest.infrastructure.gmail;

import com.scrooge.crm.clientrequest.domain.mailbox.CredentialCipherPort;
import com.scrooge.crm.clientrequest.infrastructure.config.GmailProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM, a fresh 96-bit nonce per encryption, the key id bound in as associated data. Output is
 * {@code base64(nonce || ciphertext || tag)}. Same scheme as Meeting Copilot. Without a key configured
 * nothing can be sealed, and Gmail stays switched off.
 */
@Component
class AesGcmCredentialCipherAdapter implements CredentialCipherPort {

    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final String keyId;
    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    AesGcmCredentialCipherAdapter(GmailProperties properties) {
        this.keyId = properties.credentialKeyId();
        String encoded = properties.credentialEncryptionKey();
        if (encoded == null || encoded.isBlank()) {
            this.key = null;
            return;
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(encoded.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("crm.client-request.gmail.credential-encryption-key must be base64");
        }
        if (bytes.length != 32) {
            throw new IllegalStateException("crm.client-request.gmail.credential-encryption-key must decode to 32 bytes");
        }
        this.key = new SecretKeySpec(bytes, "AES");
    }

    @Override
    public boolean isConfigured() {
        return key != null;
    }

    @Override
    public Encrypted encrypt(String plaintext) {
        requireKey();
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(keyId.getBytes(StandardCharsets.UTF_8));
            byte[] sealed = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[NONCE_BYTES + sealed.length];
            System.arraycopy(nonce, 0, out, 0, NONCE_BYTES);
            System.arraycopy(sealed, 0, out, NONCE_BYTES, sealed.length);
            return new Encrypted(Base64.getEncoder().encodeToString(out), keyId);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("could not encrypt a stored secret", e);
        }
    }

    @Override
    public String decrypt(String ciphertext, String ciphertextKeyId) {
        requireKey();
        if (!keyId.equals(ciphertextKeyId)) {
            throw new IllegalStateException("a stored secret was sealed with a key this deployment does not hold");
        }
        try {
            byte[] in = Base64.getDecoder().decode(ciphertext);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, Arrays.copyOfRange(in, 0, NONCE_BYTES)));
            cipher.updateAAD(ciphertextKeyId.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(in, NONCE_BYTES, in.length - NONCE_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("a stored secret could not be decrypted");
        }
    }

    private void requireKey() {
        if (key == null) {
            throw new IllegalStateException("no credential encryption key is configured");
        }
    }
}

package com.scrooge.crm.meetingcopilot.infrastructure.connector;

import com.scrooge.crm.meetingcopilot.domain.connector.CredentialCipherPort;
import com.scrooge.crm.meetingcopilot.infrastructure.config.OAuthProperties;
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
 * AES-256-GCM sealing of stored secrets. A fresh random 96-bit nonce per encryption; the key id is bound
 * in as additional authenticated data, so a ciphertext cannot be re-labelled as belonging to another key.
 * The output is {@code base64(nonce || ciphertext || tag)}. The key comes from the environment
 * ({@code CRM_COPILOT_CREDENTIAL_ENCRYPTION_KEY}); in AWS that is the same variable fed from a secrets
 * manager, with no change here.
 *
 * <p>ponytail: one active key. Rotation is a second key id kept alongside this one for decryption only;
 * the stored key id on every row is what makes that possible without a migration.
 */
@Component
class AesGcmCredentialCipherAdapter implements CredentialCipherPort {

    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final String keyId;
    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    AesGcmCredentialCipherAdapter(OAuthProperties properties) {
        this.keyId = properties.credentialKeyId();
        this.key = new SecretKeySpec(Base64.getDecoder().decode(properties.credentialEncryptionKey().trim()), "AES");
    }

    @Override
    public Encrypted encrypt(String plaintext) {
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
            // Deliberately no detail: not the ciphertext, not the cause's message.
            throw new IllegalStateException("a stored secret could not be decrypted");
        }
    }
}

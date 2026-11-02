package com.scrooge.crm.clientmanagement.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.infrastructure.config.CryptoProperties;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class AesGcmPayloadEncryptionAdapterTest {

    private static final String KEY_ID = "test-key-id";
    private static final String SECRET_KEY_BASE64 = Base64.getEncoder().encodeToString(
        "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)
    );

    private final CryptoProperties properties = new CryptoProperties(KEY_ID, SECRET_KEY_BASE64);
    private final AesGcmPayloadEncryptionAdapter adapter = new AesGcmPayloadEncryptionAdapter(properties);

    @Test
    void encryptionPropertiesRequireAnExplicitKeyAndIdentifier() {
        assertThatThrownBy(() -> new CryptoProperties(null, SECRET_KEY_BASE64))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("crm.crypto.key-id");
        assertThatThrownBy(() -> new CryptoProperties(KEY_ID, null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("crm.crypto.secret-key");
    }

    @Test
    void encryptionRejectsKeysShorterThan256Bits() {
        String shortKey = Base64.getEncoder().encodeToString("0123456789abcdef".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> new AesGcmPayloadEncryptionAdapter(new CryptoProperties(KEY_ID, shortKey)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("256 bits");
    }

    @Test
    void encryptsPayloadWithIvAndAuthenticatesCiphertext() throws Exception {
        byte[] plaintext = "hello-world-payload".getBytes(StandardCharsets.UTF_8);

        EncryptedPayload encrypted = adapter.encrypt(plaintext);

        assertThat(encrypted.keyId()).isEqualTo(KEY_ID);
        assertThat(encrypted.ciphertext()).isNotEmpty();
        assertThat(encrypted.ciphertext().length).isGreaterThan(12 + 16);

        // Verify decryption using standard GCM with the prepended 12-byte IV
        ByteBuffer buffer = ByteBuffer.wrap(encrypted.ciphertext());
        byte[] iv = new byte[12];
        buffer.get(iv);
        byte[] cipherBytes = new byte[buffer.remaining()];
        buffer.get(cipherBytes);

        SecretKey key = new SecretKeySpec(Base64.getDecoder().decode(SECRET_KEY_BASE64), "AES");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] decrypted = cipher.doFinal(cipherBytes);

        assertThat(new String(decrypted, StandardCharsets.UTF_8)).isEqualTo("hello-world-payload");
    }

    @Test
    void separateEncryptionsProduceDifferentIvAndCiphertext() {
        byte[] plaintext = "identical-data".getBytes(StandardCharsets.UTF_8);

        EncryptedPayload first = adapter.encrypt(plaintext);
        EncryptedPayload second = adapter.encrypt(plaintext);

        assertThat(first.ciphertext()).isNotEqualTo(second.ciphertext());
    }

    @Test
    void emptyOrNullPlaintextThrowsIllegalArgumentException() {
        assertThatThrownBy(() -> adapter.encrypt((byte[]) null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> adapter.encrypt(new byte[0]))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void decryptsEncryptedPayloadRoundTrip() {
        String original = "sensitive.client.email@example.com";
        EncryptedPayload encrypted = adapter.encrypt(original);

        String decrypted = adapter.decrypt(encrypted);
        assertThat(decrypted).isEqualTo(original);
    }

    @Test
    void decryptBytesWithMismatchedKeyIdThrowsIllegalArgumentException() {
        EncryptedPayload encrypted = adapter.encrypt("test");
        EncryptedPayload mismatched = new EncryptedPayload("other-key", encrypted.ciphertext());

        assertThatThrownBy(() -> adapter.decryptBytes(mismatched))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Unknown encryption key ID");
    }

    @Test
    void decryptBytesWithCorruptedCiphertextThrowsIllegalStateException() {
        EncryptedPayload encrypted = adapter.encrypt("test");
        byte[] corruptedCiphertext = encrypted.ciphertext().clone();
        corruptedCiphertext[corruptedCiphertext.length - 1] ^= 0x01; // flip a bit in auth tag
        EncryptedPayload corrupted = new EncryptedPayload(encrypted.keyId(), corruptedCiphertext);

        assertThatThrownBy(() -> adapter.decryptBytes(corrupted))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Payload decryption failed");
    }

    @Test
    void decryptWithNullOrEmptyPayloadThrowsIllegalArgumentException() {
        assertThatThrownBy(() -> adapter.decrypt(null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> adapter.decryptBytes(new EncryptedPayload(KEY_ID, new byte[0])))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void additionalAuthenticatedDataMustMatchToDecrypt() {
        byte[] aad = "client-nric:v1:SG:one".getBytes(StandardCharsets.UTF_8);
        EncryptedPayload sealed = adapter.encrypt("S1234567D".getBytes(StandardCharsets.UTF_8), aad);

        assertThat(adapter.decryptBytes(sealed, aad)).isEqualTo("S1234567D".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> adapter.decryptBytes(sealed, "client-nric:v1:SG:two".getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> adapter.decryptBytes(sealed)).isInstanceOf(IllegalStateException.class);
        EncryptedPayload plain = adapter.encrypt("S1234567D".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> adapter.decryptBytes(plain, aad)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> adapter.encrypt(new byte[] {1}, new byte[0])).isInstanceOf(IllegalArgumentException.class);
    }
}

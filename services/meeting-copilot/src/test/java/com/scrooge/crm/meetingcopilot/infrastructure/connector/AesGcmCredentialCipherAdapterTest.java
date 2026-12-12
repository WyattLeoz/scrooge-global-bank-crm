package com.scrooge.crm.meetingcopilot.infrastructure.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.meetingcopilot.domain.connector.CredentialCipherPort.Encrypted;
import com.scrooge.crm.meetingcopilot.infrastructure.config.OAuthProperties;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** The real AES-256-GCM adapter - no fakes: what makes a stored refresh token safe to leave in a database. */
class AesGcmCredentialCipherAdapterTest {

    private static String key(int seed) {
        byte[] bytes = new byte[32];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (seed + i);
        }
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static AesGcmCredentialCipherAdapter cipher(String key, String keyId) {
        return new AesGcmCredentialCipherAdapter(new OAuthProperties(null, null, key, keyId, null, null));
    }

    @Test
    void decryptingWhatWasEncryptedRestoresThePlaintext() {
        AesGcmCredentialCipherAdapter cipher = cipher(key(1), "k1");

        Encrypted sealed = cipher.encrypt("1//0g-a-google-refresh-token");

        assertThat(sealed.keyId()).isEqualTo("k1");
        assertThat(cipher.decrypt(sealed.ciphertext(), sealed.keyId())).isEqualTo("1//0g-a-google-refresh-token");
    }

    @Test
    void theCiphertextNeverContainsThePlaintextAndEveryEncryptionIsDifferent() {
        AesGcmCredentialCipherAdapter cipher = cipher(key(1), "k1");

        Encrypted first = cipher.encrypt("refresh-token-value");
        Encrypted second = cipher.encrypt("refresh-token-value");

        assertThat(first.ciphertext()).doesNotContain("refresh-token-value");
        assertThat(new String(Base64.getDecoder().decode(first.ciphertext()), java.nio.charset.StandardCharsets.ISO_8859_1))
                .doesNotContain("refresh-token-value");
        // A fresh random nonce per encryption: equal secrets are not recognisable as equal in the database.
        assertThat(first.ciphertext()).isNotEqualTo(second.ciphertext());
    }

    @Test
    void aTamperedCiphertextIsRefusedWithoutEchoingAnything() {
        AesGcmCredentialCipherAdapter cipher = cipher(key(1), "k1");
        byte[] raw = Base64.getDecoder().decode(cipher.encrypt("refresh-token-value").ciphertext());
        raw[raw.length - 1] ^= 0x01; // flip a bit in the authentication tag
        String tampered = Base64.getEncoder().encodeToString(raw);

        assertThatThrownBy(() -> cipher.decrypt(tampered, "k1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("a stored secret could not be decrypted")
                .hasNoCause();
    }

    @Test
    void garbageThatIsNotEvenBase64IsRefusedTheSameWay() {
        assertThatThrownBy(() -> cipher(key(1), "k1").decrypt("not base64 !!", "k1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("a stored secret could not be decrypted");
    }

    @Test
    void aDifferentKeyCannotDecryptEvenUnderTheSameKeyId() {
        Encrypted sealed = cipher(key(1), "k1").encrypt("refresh-token-value");

        assertThatThrownBy(() -> cipher(key(2), "k1").decrypt(sealed.ciphertext(), "k1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("a stored secret could not be decrypted");
    }

    @Test
    void aCiphertextSealedWithAKeyThisDeploymentDoesNotHoldIsRefused() {
        Encrypted sealed = cipher(key(1), "old-key").encrypt("refresh-token-value");

        assertThatThrownBy(() -> cipher(key(1), "k1").decrypt(sealed.ciphertext(), "old-key"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not hold");
    }
}

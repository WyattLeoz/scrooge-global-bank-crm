package com.scrooge.crm.clientmanagement.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.client.Nric;
import com.scrooge.crm.clientmanagement.domain.client.NricProtectionPort.ProtectedNric;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.infrastructure.config.CryptoProperties;
import com.scrooge.crm.clientmanagement.infrastructure.config.NricProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Proves the stored forms against {@code nric-vectors.json}, which the demo seed's Python tests read
 * too: both languages must produce the same ciphertext and hash byte for byte.
 */
class NricProtectorTest {

    private static final HexFormat HEX = HexFormat.of();
    private static final JsonNode VECTORS = load();

    @Test
    void everySharedVectorIsReproducedExactly() {
        for (JsonNode vector : VECTORS.path("vectors")) {
            byte[] iv = HEX.parseHex(vector.path("iv").asString());
            NricProtector protector = protector(new FixedIv(iv));
            Nric nric = Nric.of(vector.path("input").asString());
            String legalEntityId = vector.path("legalEntityId").asString();
            UUID clientId = UUID.fromString(vector.path("clientId").asString());

            ProtectedNric stored = protector.protect(nric, legalEntityId, clientId);

            assertThat(nric.value()).isEqualTo(vector.path("nric").asString());
            assertThat(new String(NricProtector.aad(legalEntityId, clientId), StandardCharsets.UTF_8))
                .isEqualTo(vector.path("aad").asString());
            assertThat(HEX.formatHex(stored.ciphertext().ciphertext())).isEqualTo(vector.path("ciphertext").asString());
            assertThat(stored.ciphertext().keyId()).isEqualTo(VECTORS.path("encryptionKeyId").asString());
            assertThat(stored.hmac()).isEqualTo(vector.path("hmac").asString()).matches("^[0-9a-f]{64}$");
            assertThat(stored.last4()).isEqualTo(vector.path("last4").asString());
            assertThat(stored.masked()).isEqualTo(vector.path("masked").asString());
        }
    }

    @Test
    void theSharedInvalidValuesAreRejected() {
        for (JsonNode invalid : VECTORS.path("invalid")) {
            assertThat(Nric.isValid(invalid.asString())).as(invalid.asString()).isFalse();
        }
    }

    @Test
    void theCiphertextDecryptsOnlyWithItsOwnRowsAad() {
        AesGcmPayloadEncryptionAdapter encryption = encryption(new SecureRandom());
        NricProtector protector = new NricProtector(encryption, new NricProperties(VECTORS.path("indexKey").asString()));
        UUID clientId = UUID.randomUUID();
        EncryptedPayload sealed = protector.protect(Nric.of("S1234567D"), "SG-TEST-ENTITY", clientId).ciphertext();

        assertThat(new String(encryption.decryptBytes(sealed, NricProtector.aad("SG-TEST-ENTITY", clientId)),
            StandardCharsets.UTF_8)).isEqualTo("S1234567D");
        assertThatThrownBy(() -> encryption.decryptBytes(sealed, NricProtector.aad("SG-TEST-ENTITY", UUID.randomUUID())))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> encryption.decryptBytes(sealed, NricProtector.aad("SG-OTHER-ENTITY", clientId)))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> encryption.decryptBytes(sealed)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theHashDependsOnTheLegalEntityAndTheKey() {
        NricProtector protector = protector(new SecureRandom());
        Nric nric = Nric.of("S1234567D");
        assertThat(protector.indexHash(nric, "SG-TEST-ENTITY")).isNotEqualTo(protector.indexHash(nric, "SG-OTHER-ENTITY"));
        NricProtector otherKey = new NricProtector(encryption(new SecureRandom()),
            new NricProperties("c3ludGhldGljLXRlc3QtbnJpYy1pbmRleC1rZXktMzI="));
        assertThat(otherKey.indexHash(nric, "SG-TEST-ENTITY")).isNotEqualTo(protector.indexHash(nric, "SG-TEST-ENTITY"));
    }

    @Test
    void anIndexKeyThatIsNot256BitsIsRefused() {
        assertThatThrownBy(() -> new NricProtector(encryption(new SecureRandom()), new NricProperties("c2hvcnQ=")))
            .hasMessage("NRIC index key must be 256 bits");
        assertThatThrownBy(() -> new NricProperties(" ")).hasMessage("crm.nric.index-key is required");
        assertThat(new NricProperties("c2hvcnQ=")).hasToString("NricProperties[indexKey=<redacted>]");
    }

    private static NricProtector protector(SecureRandom random) {
        return new NricProtector(encryption(random), new NricProperties(VECTORS.path("indexKey").asString()));
    }

    private static AesGcmPayloadEncryptionAdapter encryption(SecureRandom random) {
        return new AesGcmPayloadEncryptionAdapter(
            new CryptoProperties(VECTORS.path("encryptionKeyId").asString(), VECTORS.path("encryptionKey").asString()), random);
    }

    private static JsonNode load() {
        try (InputStream in = NricProtectorTest.class.getResourceAsStream("/nric-vectors.json")) {
            return new ObjectMapper().readTree(in);
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** Hands out one known IV, so the ciphertext can be compared with the shared vector. */
    private static final class FixedIv extends SecureRandom {

        private final byte[] iv;

        FixedIv(byte[] iv) {
            this.iv = iv;
        }

        @Override
        public void nextBytes(byte[] bytes) {
            System.arraycopy(iv, 0, bytes, 0, bytes.length);
        }
    }
}

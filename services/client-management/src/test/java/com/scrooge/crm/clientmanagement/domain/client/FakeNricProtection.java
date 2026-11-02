package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/**
 * A deterministic stand-in for the NRIC/FIN protector in unit tests: the "hash" is a plain SHA-256 and
 * the "ciphertext" a fixed marker, so a test can assert what was stored without the real keys.
 */
public final class FakeNricProtection implements NricProtectionPort {

    @Override
    public ProtectedNric protect(Nric nric, String legalEntityId, UUID clientId) {
        return new ProtectedNric(
            new EncryptedPayload("fake-key", ("sealed:" + clientId).getBytes(StandardCharsets.UTF_8)),
            indexHash(nric, legalEntityId),
            nric.last4()
        );
    }

    @Override
    public String indexHash(Nric nric, String legalEntityId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest((legalEntityId + ":" + nric.value()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public String hashOf(String nric, String legalEntityId) {
        return indexHash(Nric.of(nric), legalEntityId);
    }
}

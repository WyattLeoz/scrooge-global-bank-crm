package com.scrooge.crm.clientmanagement.infrastructure.security;

import com.scrooge.crm.clientmanagement.domain.client.Nric;
import com.scrooge.crm.clientmanagement.domain.client.NricProtectionPort;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import com.scrooge.crm.clientmanagement.infrastructure.config.NricProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Stores an NRIC/FIN as AES-256-GCM ciphertext under the client-crypto key, bound by AAD
 * {@code client-nric:v1:<legalEntityId>:<clientId>} to its row, and as an HMAC-SHA256 over
 * {@code <legalEntityId>:<nric>} under the separate index key. The legal entity in the hash input keeps
 * one person's hashes unlinkable across entities. The demo seed reproduces both byte for byte; the
 * shared vectors in {@code src/test/resources/nric-vectors.json} prove it.
 */
@Component
public class NricProtector implements NricProtectionPort {

    private static final String HMAC = "HmacSHA256";

    private final PayloadEncryptionPort encryption;
    private final SecretKeySpec indexKey;

    public NricProtector(PayloadEncryptionPort encryption, NricProperties properties) {
        byte[] keyBytes = Base64.getDecoder().decode(properties.indexKey());
        if (keyBytes.length != 32) {
            throw new IllegalArgumentException("NRIC index key must be 256 bits");
        }
        this.encryption = encryption;
        this.indexKey = new SecretKeySpec(keyBytes, HMAC);
    }

    /** The AAD that binds an NRIC/FIN ciphertext to one client row. */
    public static byte[] aad(String legalEntityId, UUID clientId) {
        return ("client-nric:v1:" + legalEntityId + ":" + clientId).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public ProtectedNric protect(Nric nric, String legalEntityId, UUID clientId) {
        requireOwner(legalEntityId, clientId);
        return new ProtectedNric(
            encryption.encrypt(nric.value().getBytes(StandardCharsets.UTF_8), aad(legalEntityId, clientId)),
            indexHash(nric, legalEntityId),
            nric.last4()
        );
    }

    @Override
    public String indexHash(Nric nric, String legalEntityId) {
        if (nric == null || legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("NRIC/FIN and legal entity are required");
        }
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(indexKey);
            byte[] digest = mac.doFinal((legalEntityId + ":" + nric.value()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("NRIC/FIN hashing failed", exception);
        }
    }

    private static void requireOwner(String legalEntityId, UUID clientId) {
        if (legalEntityId == null || legalEntityId.isBlank() || clientId == null) {
            throw new IllegalArgumentException("legal entity and client are required");
        }
    }
}

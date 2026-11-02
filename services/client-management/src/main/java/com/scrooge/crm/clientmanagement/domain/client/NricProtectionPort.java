package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import java.util.UUID;

/**
 * Turns an NRIC/FIN into the only forms Client Management keeps: ciphertext bound to its client row,
 * and a keyed hash for uniqueness and for matching a document. Nothing decrypts the ciphertext today;
 * it is kept for record-keeping and for re-keying the hash later.
 */
public interface NricProtectionPort {

    /** Ciphertext bound to {@code legalEntityId} and {@code clientId}, the index hash and the last 4. */
    ProtectedNric protect(Nric nric, String legalEntityId, UUID clientId);

    /** The index hash alone: lowercase hex HMAC-SHA256 over {@code <legalEntityId>:<nric>}. */
    String indexHash(Nric nric, String legalEntityId);

    /** What a client row holds for its NRIC/FIN. */
    record ProtectedNric(EncryptedPayload ciphertext, String hmac, String last4) {

        public ProtectedNric {
            if (ciphertext == null || hmac == null || last4 == null) {
                throw new IllegalArgumentException("ciphertext, hash and last 4 are required");
            }
        }

        public String masked() {
            return Nric.mask(last4);
        }
    }
}

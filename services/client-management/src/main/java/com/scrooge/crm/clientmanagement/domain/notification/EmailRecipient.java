package com.scrooge.crm.clientmanagement.domain.notification;

import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import java.util.UUID;

public record EmailRecipient(
    UUID recipientId,
    String addressFingerprint,
    EncryptedPayload encryptedAddress
) {

    private static final String FINGERPRINT_HEX = "[0-9a-f]{64}";

    public EmailRecipient {
        if (recipientId == null || encryptedAddress == null) {
            throw new IllegalArgumentException("email recipient fields are required");
        }
        if (addressFingerprint == null || !addressFingerprint.matches(FINGERPRINT_HEX)) {
            throw new IllegalArgumentException("address fingerprint must be lowercase 256-bit hex");
        }
    }
}

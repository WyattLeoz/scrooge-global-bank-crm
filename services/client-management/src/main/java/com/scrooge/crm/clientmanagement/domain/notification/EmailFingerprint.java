package com.scrooge.crm.clientmanagement.domain.notification;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Stable, one-way recipient fingerprint used to deduplicate notification delivery across services
 * without storing a deliverable address. Shared by every notification producer so the same address
 * always yields the same fingerprint.
 */
public final class EmailFingerprint {

    private EmailFingerprint() {
    }

    public static String sha256Hex(String value) {
        if (value == null) {
            throw new IllegalArgumentException("fingerprint input is required");
        }
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}

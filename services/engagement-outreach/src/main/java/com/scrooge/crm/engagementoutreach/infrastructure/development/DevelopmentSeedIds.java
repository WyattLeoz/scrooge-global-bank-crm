package com.scrooge.crm.engagementoutreach.infrastructure.development;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.UUID;

/** Shared dev's Python uuid.uuid5 namespace and client identifiers (scripts/db/seed_demo.py). */
public final class DevelopmentSeedIds {
    private static final UUID NAMESPACE = UUID.fromString("5d3f0f8e-2c41-4f2a-9a57-6b1d1d3c0e11");
    public static final String VERSION = "outreach-v1";

    private DevelopmentSeedIds() { }

    public static UUID client(String owner, int slot) {
        return id("client:" + owner.toLowerCase(Locale.ROOT) + ":" + slot);
    }

    public static UUID id(String name) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            digest.update(ByteBuffer.allocate(16).putLong(NAMESPACE.getMostSignificantBits())
                    .putLong(NAMESPACE.getLeastSignificantBits()).array());
            byte[] hash = digest.digest(name.getBytes(StandardCharsets.UTF_8));
            hash[6] = (byte) ((hash[6] & 0x0f) | 0x50);
            hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
            ByteBuffer bytes = ByteBuffer.wrap(hash);
            return new UUID(bytes.getLong(), bytes.getLong());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}

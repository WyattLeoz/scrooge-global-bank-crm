package com.scrooge.crm.usermanagement.domain.emailchange;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.notification.NotificationClaimService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationDispatchService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationKey;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutbox;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutboxRepository;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutcome;
import com.scrooge.crm.usermanagement.domain.notification.NotificationPort;
import com.scrooge.crm.usermanagement.domain.notification.NotificationResult;
import com.scrooge.crm.usermanagement.domain.notification.NotificationStatus;
import com.scrooge.crm.usermanagement.domain.notification.NotificationType;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Derives email-change codes without storing a recoverable code in the database. */
public final class EmailChangeCodes {

    private static final String HMAC_SHA_256 = "HmacSHA256";
    private static final BigInteger CODE_SPACE = BigInteger.valueOf(100_000_000L);

    private final VerificationSecretPort secrets;

    public EmailChangeCodes(VerificationSecretPort secrets) {
        this.secrets = Objects.requireNonNull(secrets, "secrets must not be null");
    }

    /** Returns the eight-digit code for this particular request issue. */
    public String codeFor(UUID requestId, Instant expiresAt) {
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        long code = new BigInteger(1, hmac(requestIssueMaterial(requestId, expiresAt)))
                .mod(CODE_SPACE)
                .longValueExact();
        return "%08d".formatted(code);
    }

    /** Returns the non-reversible database value for a user-submitted code. */
    public byte[] verificationHash(UUID requestId, String code) {
        Objects.requireNonNull(requestId, "requestId must not be null");
        if (code == null || !code.matches("\\d{8}")) {
            throw new IllegalArgumentException("code must be eight digits");
        }
        return hmac(concatenate("verify".getBytes(StandardCharsets.UTF_8), uuidBytes(requestId),
                code.getBytes(StandardCharsets.UTF_8)));
    }

    /** Constant-time comparison of a submitted code with the stored verification hash. */
    public boolean matches(UUID requestId, String code, byte[] storedHash) {
        Objects.requireNonNull(storedHash, "storedHash must not be null");
        return MessageDigest.isEqual(verificationHash(requestId, code), storedHash);
    }

    private byte[] hmac(byte[] material) {
        byte[] secret = Objects.requireNonNull(secrets.verificationSecret(), "verification secret must not be null");
        if (secret.length == 0) {
            throw new IllegalStateException("verification secret must not be empty");
        }
        try {
            Mac mac = Mac.getInstance(HMAC_SHA_256);
            mac.init(new SecretKeySpec(secret, HMAC_SHA_256));
            return mac.doFinal(material);
        } catch (NoSuchAlgorithmException | InvalidKeyException exception) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", exception);
        }
    }

    private static byte[] requestIssueMaterial(UUID requestId, Instant expiresAt) {
        return concatenate(uuidBytes(requestId), ByteBuffer.allocate(Long.BYTES)
                .putLong(expiresAt.getEpochSecond() * 1_000_000L + expiresAt.getNano() / 1_000L)
                .array());
    }

    private static byte[] uuidBytes(UUID value) {
        return ByteBuffer.allocate(2 * Long.BYTES)
                .putLong(value.getMostSignificantBits())
                .putLong(value.getLeastSignificantBits())
                .array();
    }

    private static byte[] concatenate(byte[]... parts) {
        int length = 0;
        for (byte[] part : parts) {
            length += part.length;
        }
        byte[] combined = new byte[length];
        int offset = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, combined, offset, part.length);
            offset += part.length;
        }
        return combined;
    }
}

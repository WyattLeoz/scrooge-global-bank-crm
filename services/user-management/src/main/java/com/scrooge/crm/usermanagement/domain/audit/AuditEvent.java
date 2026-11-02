package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One immutable audit record, as it crosses {@link AuditPort} to the final store.
 *
 * <p>Carries actor, affected user, action, server occurrence time, outcome and
 * correlation information, which is what Feature 1 requires. It carries no client
 * identifier: Appendix 2's audit structure is client-oriented, user events have no
 * client, and fabricating one is forbidden - {@link #targetUserId} is the user-event
 * equivalent.
 *
 * @param eventId globally unique and immutable; the final store's idempotency key
 * @param actorUserId null for a system-originated event such as a scheduled reconciliation
 * @param targetUserId null when the event concerns no single user
 * @param occurredAt server occurrence time, always from an injected {@code Clock}
 * @param contentDigest the fingerprint of this event as recorded; see {@link #of}
 * @param reasonCode an uppercase code saying why, such as {@code PASSWORD_INCORRECT}; null for
 *        the events that need none, which is most of them
 */
public record AuditEvent(
        UUID eventId,
        AuditAction action,
        AuditOutcome outcome,
        UUID actorUserId,
        UUID targetUserId,
        Instant occurredAt,
        CorrelationId correlationId,
        AuditPayload payload,
        String contentDigest,
        String reasonCode) {

    /** Hex SHA-256. */
    public static final int DIGEST_LENGTH = 64;

    /** The shared audit contract's reason-code shape. */
    private static final Pattern REASON_CODE = Pattern.compile("[A-Z][A-Z0-9_]{1,79}");

    /**
     * Separates the digest's components.
     *
     * <p>A unit separator cannot occur in any component, so no value can impersonate
     * a field boundary and two different events cannot digest alike. Built from its
     * code point rather than written as a {@code \\u001f} escape, because such an
     * escape readily becomes a literal control byte in the source file, which makes
     * the whole file binary as far as git is concerned and discards its diffs.
     */
    private static final String UNIT_SEPARATOR = String.valueOf((char) 0x1f);

    public AuditEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        Objects.requireNonNull(correlationId, "correlationId must not be null");
        Objects.requireNonNull(payload, "payload must not be null");
        if (contentDigest == null || contentDigest.length() != DIGEST_LENGTH) {
            throw new IllegalArgumentException("contentDigest must be a " + DIGEST_LENGTH + "-character hex digest");
        }
        if (reasonCode != null && !REASON_CODE.matcher(reasonCode).matches()) {
            throw new IllegalArgumentException("reasonCode must be an uppercase enum-style code");
        }
    }

    /** An event without a reason code, as every event was before reason codes existed. */
    public AuditEvent(
            UUID eventId,
            AuditAction action,
            AuditOutcome outcome,
            UUID actorUserId,
            UUID targetUserId,
            Instant occurredAt,
            CorrelationId correlationId,
            AuditPayload payload,
            String contentDigest) {
        this(eventId, action, outcome, actorUserId, targetUserId, occurredAt, correlationId, payload,
                contentDigest, null);
    }

    /**
     * Creates a new event, digesting its content once.
     *
     * <p>The digest is computed here and then <b>carried</b>, not recomputed on demand.
     * That matters because the payload is persisted in a PostgreSQL {@code jsonb}
     * column, and jsonb is not byte-preserving: it reorders object keys and
     * re-renders separators, so a digest recomputed after a round trip would not match
     * the original. Storing the digest makes it a property of the event as recorded
     * rather than a function of however the database chose to normalise it.
     *
     * <p>The event ID is excluded from the digest on purpose: the final store compares
     * digests <em>for a given</em> event ID, to tell an identical retry, which is
     * already delivered, from an attempt to replace that ID with different content,
     * which must be refused.
     */
    public static AuditEvent of(
            UUID eventId,
            AuditAction action,
            AuditOutcome outcome,
            UUID actorUserId,
            UUID targetUserId,
            Instant occurredAt,
            CorrelationId correlationId,
            AuditPayload payload) {
        return of(eventId, action, outcome, actorUserId, targetUserId, occurredAt, correlationId, null, payload);
    }

    /**
     * Creates a new event that carries a reason code.
     *
     * <p>The code joins the digest only when present, so every event created without one keeps
     * exactly the digest it had before reason codes existed, and a retry in flight across that
     * deployment is not refused as a conflict.
     */
    public static AuditEvent of(
            UUID eventId,
            AuditAction action,
            AuditOutcome outcome,
            UUID actorUserId,
            UUID targetUserId,
            Instant occurredAt,
            CorrelationId correlationId,
            String reasonCode,
            AuditPayload payload) {

        String digest = digestOf(action, outcome, actorUserId, targetUserId, occurredAt, correlationId, payload,
                reasonCode);
        return new AuditEvent(eventId, action, outcome, actorUserId, targetUserId, occurredAt,
                correlationId, payload, digest, reasonCode);
    }

    private static String digestOf(
            AuditAction action,
            AuditOutcome outcome,
            UUID actorUserId,
            UUID targetUserId,
            Instant occurredAt,
            CorrelationId correlationId,
            AuditPayload payload,
            String reasonCode) {

        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        Objects.requireNonNull(correlationId, "correlationId must not be null");
        Objects.requireNonNull(payload, "payload must not be null");

        String canonical = String.join(UNIT_SEPARATOR,
                action.name(),
                outcome.name(),
                String.valueOf(actorUserId),
                String.valueOf(targetUserId),
                occurredAt.toString(),
                correlationId.value(),
                payload.json());
        if (reasonCode != null) {
            canonical = canonical + UNIT_SEPARATOR + reasonCode;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            // Every Java platform is required to provide SHA-256.
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    /**
     * Never includes the payload, so logging an event cannot leak audit content.
     * {@link AuditPayload#toString()} would already redact it; this is the second
     * layer.
     */
    @Override
    public String toString() {
        return "AuditEvent[eventId=" + eventId
                + ", action=" + action
                + ", outcome=" + outcome
                + ", reasonCode=" + reasonCode
                + ", occurredAt=" + occurredAt + ']';
    }
}

package com.scrooge.crm.usermanagement.domain;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/**
 * Stops one logical operation from producing two audit events.
 *
 * <p>{@code uq_audit_outbox_idempotency_key} enforces uniqueness on this value, so a
 * replayed operation cannot append a second record for the same action.
 *
 * <p><b>Both factories derive the key from a natural key</b> - something that
 * identifies the operation itself. There is deliberately no factory that invents one.
 * A key derived from a freshly generated value would provide uniqueness while
 * providing no idempotency at all: it would satisfy the unique constraint and defeat
 * its entire purpose, and it would do so at the call sites that most need the
 * guarantee. Requiring the caller to name the natural key makes "what makes this the
 * same operation?" a question that must be answered rather than skipped.
 *
 * <p>The two natural keys this service has are:
 * <ul>
 *   <li>the caller's required {@code Idempotency-Key} header, for request-driven
 *       mutations - see {@link #forRequest};</li>
 *   <li>the session identity {@code (subject, origin_jti)}, for the one-time session
 *       transitions - see {@link #forSession}.</li>
 * </ul>
 *
 * <p>Delivery retries need neither: they redeliver a persisted event ID and never
 * create a new audit event.
 *
 * <p>Not a security primitive. {@link UUID#nameUUIDFromBytes} is MD5-based and is used
 * only to fold arbitrary-length inputs into the 128-character column without
 * collisions that matter at this scale. Nothing authenticates on it.
 */
public record AuditIdempotencyKey(String value) {

    /** Matches the {@code idempotency_key} column width. */
    public static final int MAX_LENGTH = 128;

    public AuditIdempotencyKey {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("idempotency key must not be blank");
        }
        if (value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("idempotency key must not exceed " + MAX_LENGTH + " characters");
        }
    }

    /**
     * A key that is stable across retries of one caller request.
     *
     * <p>{@code requestKey} is the operation's own natural key - normally the required
     * {@code Idempotency-Key} header. It must identify the operation, not the attempt:
     * a value generated per attempt would make every retry a new audit record.
     *
     * <p>Deterministic in {@code action} and {@code requestKey}, so a request replayed
     * after a client timeout converges on the existing record, while different actions
     * within one request stay distinct.
     */
    public static AuditIdempotencyKey forRequest(AuditAction action, String requestKey) {
        Objects.requireNonNull(action, "action must not be null");
        if (requestKey == null || requestKey.isBlank()) {
            throw new IllegalArgumentException("requestKey must not be blank");
        }
        return derive(action, requestKey);
    }

    /**
     * A key for a one-time session transition, derived from the session's own identity.
     *
     * <p>Used by {@code LOGIN_SUCCEEDED} and {@code LOGOUT_SUCCEEDED}, which must each
     * happen exactly once per session. Keying on {@code (subject, origin_jti)} rather
     * than on a caller header is what makes that hold under the two cases that matter:
     * concurrent first requests racing to establish one session, and a repeated logout
     * arriving with a different {@code Idempotency-Key}. In both, the session identity
     * is the same, so the second attempt converges on the existing record.
     *
     * <p>The caller's {@code Idempotency-Key} still governs the mutation's own replay
     * behaviour; it just does not govern the identity of a session-lifecycle audit event.
     */
    public static AuditIdempotencyKey forSession(AuditAction action, String subject, String originJti) {
        Objects.requireNonNull(action, "action must not be null");
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("subject must not be blank");
        }
        if (originJti == null || originJti.isBlank()) {
            throw new IllegalArgumentException("originJti must not be blank");
        }
        // Unit separator: cannot appear in a Cognito subject or origin_jti, so two
        // different sessions cannot collide by concatenation.
        return derive(action, subject + '' + originJti);
    }

    private static AuditIdempotencyKey derive(AuditAction action, String naturalKey) {
        String seed = action.name() + ':' + naturalKey;
        String digest = UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8)).toString();
        return new AuditIdempotencyKey(action.name() + ':' + digest);
    }

    @Override
    public String toString() {
        return value;
    }
}

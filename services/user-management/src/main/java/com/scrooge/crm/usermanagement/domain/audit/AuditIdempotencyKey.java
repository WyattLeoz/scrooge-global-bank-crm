package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/**
 * Stops one logical operation from producing two audit events.
 *
 * <p>{@code uq_audit_outbox_idempotency_key} enforces uniqueness on this value, so a
 * replayed operation cannot append a second record for the same action.
 *
 * <p><b>Every factory derives the key from a natural key</b> - something that
 * identifies the operation itself. There is deliberately no factory that invents one.
 * A key derived from a freshly generated value would provide uniqueness while
 * providing no idempotency at all: it would satisfy the unique constraint and defeat
 * its entire purpose, and it would do so at the call sites that most need the
 * guarantee. Requiring the caller to name the natural key makes "what makes this the
 * same operation?" a question that must be answered rather than skipped.
 *
 * <p>The natural keys this service has are:
 * <ul>
 *   <li>the caller's required {@code Idempotency-Key} header, for request-driven
 *       mutations - see {@link #forRequest};</li>
 *   <li>the {@link SessionIdentity}, for the one-time session transitions - see
 *       {@link #forSession};</li>
 *   <li>Cognito's event ID, for a failed sign-in - see {@link #forSignInEvent};</li>
 *   <li>the session ID, for the one end record a session gets - see {@link #forSessionEnd}.</li>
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
     * <p>Takes the whole {@link SessionIdentity} rather than two loose strings so the
     * components cannot be passed in the wrong order and are already validated. Only
     * the subject and {@code origin_jti} enter the key: the authentication time is
     * preserved on the session but is not part of its identity, and including it would
     * let one session produce two keys.
     *
     * <p>The caller's {@code Idempotency-Key} still governs the mutation's own replay
     * behaviour; it just does not govern the identity of a session-lifecycle audit event.
     */
    public static AuditIdempotencyKey forSession(AuditAction action, SessionIdentity identity) {
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(identity, "identity must not be null");
        return derive(action, lengthPrefixed(identity.subject(), identity.originJti()));
    }

    /** Prefix of {@link #forSignInEvent}; the key is this followed by Cognito's event ID. */
    public static final String SIGN_IN_EVENT_PREFIX = "login-failed:";

    /** Prefix of {@link #forSessionEnd}; the key is this followed by the session's ID. */
    public static final String SESSION_END_PREFIX = "session-ended:";

    /**
     * A key for one failed sign-in, derived from the event ID Cognito gave it.
     *
     * <p>Readable rather than digested, so an operator can find the Cognito log record from the
     * audit row. A message delivered twice, or replayed after a rollback, converges on one record.
     *
     * @throws IllegalArgumentException if the event ID is blank, contains anything but letters,
     *         digits and hyphens, or would not fit the column
     */
    public static AuditIdempotencyKey forSignInEvent(String cognitoEventId) {
        if (cognitoEventId == null || !cognitoEventId.matches("[A-Za-z0-9-]+")) {
            throw new IllegalArgumentException("cognitoEventId must be letters, digits and hyphens");
        }
        return new AuditIdempotencyKey(SIGN_IN_EVENT_PREFIX + cognitoEventId);
    }

    /**
     * A key for the one end record a session gets, derived from the session's own ID.
     *
     * <p>The session ID rather than {@link #forSession}'s token identity, because a row from before
     * V2 may have no {@code origin_jti}, and every session must still end exactly once.
     */
    public static AuditIdempotencyKey forSessionEnd(UUID sessionId) {
        Objects.requireNonNull(sessionId, "sessionId must not be null");
        return new AuditIdempotencyKey(SESSION_END_PREFIX + sessionId);
    }

    /**
     * Joins components so that no two distinct component lists can produce one string.
     *
     * <p>Each component is preceded by its length, as in {@code 2:ab1:c}. A plain
     * separator would only be safe while no component can contain it - an assumption
     * about Cognito's subject and {@code origin_jti} formats that this code has no way
     * to enforce and that a provider change could silently break. Length prefixing is
     * injective whatever the components contain, so the guarantee does not rest on an
     * assumption at all: {@code ("ab", "c")} and {@code ("a", "bc")} encode differently
     * regardless of which characters they hold.
     */
    private static String lengthPrefixed(String... components) {
        StringBuilder encoded = new StringBuilder();
        for (String component : components) {
            encoded.append(component.length()).append(':').append(component);
        }
        return encoded.toString();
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

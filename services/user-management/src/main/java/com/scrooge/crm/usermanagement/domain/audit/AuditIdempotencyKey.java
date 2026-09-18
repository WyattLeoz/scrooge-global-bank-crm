package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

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
 *   <li>the {@link SessionIdentity}, for the one-time session transitions - see
 *       {@link #forSession}.</li>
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

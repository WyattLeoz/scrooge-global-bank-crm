package com.scrooge.crm.usermanagement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * An individual CRM session — the authority for whether one sign-in is still live.
 *
 * <p>This exists because Cognito cannot answer the question. Its revocation takes
 * effect only at its own endpoints, so a revoked or disabled user's unexpired
 * access token still passes signature and expiry validation at this service. The
 * row below is what actually denies access.
 *
 * <p>The identifier is server-generated and travels in the access token as a
 * custom claim. It is deliberately not Cognito's {@code origin_jti}, which AWS
 * documents only as a token-revocation identifier and whose behaviour under
 * refresh-token rotation is undocumented.
 *
 * <p>Expiry is evaluated, not stored. {@link #status} stays {@code ACTIVE} on an
 * expired session until something terminates it; validity is always decided by
 * {@link SessionPolicy}.
 */
@Entity
@Table(name = "crm_session")
public class CrmSession {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    /** Anchors the absolute deadline. Immutable: a refresh must never extend it. */
    @Column(name = "authenticated_at", nullable = false, updatable = false)
    private Instant authenticatedAt;

    @Column(name = "last_activity_at", nullable = false)
    private Instant lastActivityAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private SessionStatus status;

    @Column(name = "terminated_at")
    private Instant terminatedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "termination_reason", length = 40)
    private SessionTerminationReason terminationReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** For JPA only. */
    protected CrmSession() {
    }

    private CrmSession(UUID id, UUID userId, Instant authenticatedAt, Instant createdAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.userId = Objects.requireNonNull(userId, "userId");
        this.authenticatedAt = Objects.requireNonNull(authenticatedAt, "authenticatedAt");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.lastActivityAt = authenticatedAt;
        this.status = SessionStatus.ACTIVE;
    }

    /**
     * Opens a session for a completed authentication.
     *
     * @param authenticatedAt the token's authentication time, which anchors the
     *                        absolute deadline — not the current instant, so that
     *                        a session created lazily on first request still
     *                        expires eight hours after the user actually signed in
     */
    public static CrmSession open(UUID id, UUID userId, Instant authenticatedAt, Instant now) {
        return new CrmSession(id, userId, authenticatedAt, now);
    }

    /**
     * Advances the inactivity deadline.
     *
     * <p>Call only when {@link SessionPolicy#qualifiesAsActivity} has approved the
     * request. A terminated session is never revived, and the timestamp never moves
     * backwards.
     */
    public void recordActivity(Instant at) {
        if (status == SessionStatus.TERMINATED) {
            throw new IllegalStateException("cannot record activity on a terminated session: " + id);
        }
        if (at.isAfter(lastActivityAt)) {
            this.lastActivityAt = at;
        }
    }

    /** Ends this session. Idempotent: the first reason and time are kept. */
    public void terminate(SessionTerminationReason reason, Instant at) {
        if (status == SessionStatus.TERMINATED) {
            return;
        }
        this.status = SessionStatus.TERMINATED;
        this.terminationReason = Objects.requireNonNull(reason, "reason");
        this.terminatedAt = Objects.requireNonNull(at, "at");
    }

    public UUID id() {
        return id;
    }

    public UUID userId() {
        return userId;
    }

    public Instant authenticatedAt() {
        return authenticatedAt;
    }

    public Instant lastActivityAt() {
        return lastActivityAt;
    }

    public SessionStatus status() {
        return status;
    }

    public Instant terminatedAt() {
        return terminatedAt;
    }

    public SessionTerminationReason terminationReason() {
        return terminationReason;
    }

    public Instant createdAt() {
        return createdAt;
    }
}

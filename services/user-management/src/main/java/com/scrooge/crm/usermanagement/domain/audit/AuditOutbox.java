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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One pending audit event awaiting delivery to the final audit store.
 *
 * <p>This table is a <b>delivery journal, not the audit record</b>. A row is inserted
 * in the same local transaction as the business change it describes, so a successful
 * mutation cannot commit without its audit event, and a dispatcher later moves the
 * event to the final store. The project-lifetime history lives in the final store;
 * these rows are bookkeeping.
 *
 * <p>The state machine is:
 * <pre>
 *   PENDING --claim--> CLAIMED --markDelivered--> DELIVERED
 *                         |
 *                         +--afterFailedAttempt--> PENDING (budget remaining)
 *                         |                     \-> FAILED (budget spent)
 *                         +--markConflicted----> FAILED (terminal, never retried)
 *
 *   FAILED --reopenForRedrive--> PENDING
 * </pre>
 *
 * <p>A FAILED row is never discarded and never marked delivered: an unavailable audit
 * destination does not reverse a committed business operation, but the event must not
 * be lost either. Only an authenticated redrive releases it, and a redrive keeps the
 * original event ID so redelivery converges on the same final record.
 */
@Entity
@Table(name = "audit_outbox")
public class AuditOutbox {

    /** Matches the {@code last_error} column. Long enough for a code and a short cause. */
    public static final int MAX_LAST_ERROR_LENGTH = 500;

    /** Matches the {@code claimed_by} column. */
    public static final int MAX_CLAIMED_BY_LENGTH = 64;

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 128)
    private String idempotencyKey;

    /** Null for system-originated events. */
    @Column(name = "actor_user_id", updatable = false)
    private UUID actorUserId;

    /** Null when an event does not concern one specific user. */
    @Column(name = "target_user_id", updatable = false)
    private UUID targetUserId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 80)
    private AuditAction action;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 40)
    private AuditOutcome outcome;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "correlation_id", nullable = false, updatable = false, length = 128)
    private String correlationId;

    // Breaks the rule that domain imports only Spring Data, Jakarta Persistence,
    // Jakarta Validation and Spring's @Service/@Transactional. Reason: the column is
    // jsonb and Jakarta Persistence has no portable JSON type code, so without this
    // Hibernate binds the String as varchar and PostgreSQL rejects the INSERT.
    // `ddl-auto: validate` cannot catch that, because the mapping is only wrong at
    // write time. The alternatives are a Jackson import in domain or hand-written
    // native casts at every call site, both worse than one annotation here.
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false)
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AuditOutboxStatus status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Null until the final audit store accepts the event. */
    @Column(name = "delivered_at")
    private Instant deliveredAt;

    /** Null unless a dispatcher currently holds this row. */
    @Column(name = "claimed_at")
    private Instant claimedAt;

    /** An operational dispatcher/batch token. Never a user, session or token value. */
    @Column(name = "claimed_by", length = MAX_CLAIMED_BY_LENGTH)
    private String claimedBy;

    /** A sanitised failure code. Never a payload or provider response body. */
    @Column(name = "last_error", length = MAX_LAST_ERROR_LENGTH)
    private String lastError;

    /** Null unless the attempt budget is spent or a conflicting final record was found. */
    @Column(name = "failed_at")
    private Instant failedAt;

    @Column(name = "redrive_count", nullable = false)
    private int redriveCount;

    /**
     * The event's fingerprint, stored rather than recomputed.
     *
     * <p>{@code payload} is jsonb and jsonb is not byte-preserving - PostgreSQL
     * reorders object keys and re-renders separators - so a digest recomputed from a
     * reloaded row would not match the one the final store recorded on first delivery.
     */
    @Column(name = "content_digest", nullable = false, updatable = false, length = AuditEvent.DIGEST_LENGTH)
    private String contentDigest;

    /** For JPA only. */
    protected AuditOutbox() {
    }

    /**
     * The only way to create a row: immediately dispatchable, no attempts spent.
     *
     * <p>{@code nextAttemptAt} is the occurrence time rather than "now", so an event
     * is eligible the instant its transaction commits.
     */
    public static AuditOutbox pending(AuditEvent event, AuditIdempotencyKey idempotencyKey, Instant now) {
        Objects.requireNonNull(event, "event must not be null");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
        Objects.requireNonNull(now, "now must not be null");

        AuditOutbox outbox = new AuditOutbox();
        outbox.id = UUID.randomUUID();
        outbox.eventId = event.eventId();
        outbox.idempotencyKey = idempotencyKey.value();
        outbox.actorUserId = event.actorUserId();
        outbox.targetUserId = event.targetUserId();
        outbox.action = event.action();
        outbox.outcome = event.outcome();
        outbox.occurredAt = event.occurredAt();
        outbox.correlationId = event.correlationId().value();
        outbox.payload = event.payload().json();
        outbox.status = AuditOutboxStatus.PENDING;
        outbox.attemptCount = 0;
        outbox.nextAttemptAt = event.occurredAt();
        outbox.createdAt = now;
        outbox.redriveCount = 0;
        outbox.contentDigest = event.contentDigest();
        return outbox;
    }

    /**
     * Rebuilds the immutable event this row carries, for delivery or redelivery.
     *
     * <p>Carries the <em>stored</em> digest rather than recomputing one, so a
     * redelivery presents the same fingerprint the final store already holds even
     * though jsonb has normalised the payload's key order and separators in between.
     */
    public AuditEvent asEvent() {
        return new AuditEvent(eventId, action, outcome, actorUserId, targetUserId, occurredAt,
                new CorrelationId(correlationId), AuditPayload.stored(payload), contentDigest);
    }

    /**
     * Takes ownership for one delivery attempt.
     *
     * <p>The attempt is counted here rather than at settlement, so a dispatcher that
     * crashes mid-delivery has still spent an attempt. Counting at settlement would
     * let a record that reliably kills its dispatcher be retried forever.
     *
     * <p>Legal from PENDING, and from CLAIMED when the previous claim has gone stale -
     * reclaiming a dead dispatcher's row is how a crash between delivery and
     * settlement recovers.
     *
     * @throws IllegalStateException from a terminal status
     */
    public void claim(String claimToken, Instant now) {
        if (claimToken == null || claimToken.isBlank()) {
            throw new IllegalArgumentException("claimToken must not be blank");
        }
        if (claimToken.length() > MAX_CLAIMED_BY_LENGTH) {
            throw new IllegalArgumentException("claimToken must not exceed " + MAX_CLAIMED_BY_LENGTH);
        }
        if (status != AuditOutboxStatus.PENDING && status != AuditOutboxStatus.CLAIMED) {
            throw new IllegalStateException("cannot claim an audit outbox record in status " + status);
        }
        status = AuditOutboxStatus.CLAIMED;
        claimedAt = now;
        claimedBy = claimToken;
        attemptCount++;
    }

    /** CLAIMED to DELIVERED, once the final store confirms durable acceptance. */
    public void markDelivered(Instant now) {
        requireClaimed("mark delivered");
        status = AuditOutboxStatus.DELIVERED;
        deliveredAt = now;
        failedAt = null;
        lastError = null;
        releaseClaim();
    }

    /**
     * CLAIMED back to PENDING with backoff, or to FAILED once the attempt budget is
     * spent.
     *
     * <p>The three-attempt exhaustion rule lives here, expressed through the pure
     * policy so the boundary is unit-testable without a database.
     */
    public void afterFailedAttempt(AuditDispatchPolicy policy, String lastError, Instant now) {
        Objects.requireNonNull(policy, "policy must not be null");
        requireClaimed("record a failed attempt for");
        this.lastError = truncateError(lastError);
        if (policy.permitsAnotherAttempt(attemptCount)) {
            status = AuditOutboxStatus.PENDING;
            nextAttemptAt = policy.nextAttemptAt(attemptCount, now);
            failedAt = null;
        } else {
            status = AuditOutboxStatus.FAILED;
            failedAt = now;
        }
        releaseClaim();
    }

    /**
     * CLAIMED to FAILED immediately, whatever the attempt count.
     *
     * <p>Used only when the final store already holds a <em>different</em> event under
     * this event ID. Retrying cannot help and overwriting is exactly what must never
     * happen, so the row is retained for investigation rather than retried or discarded.
     */
    public void markConflicted(String lastError, Instant now) {
        requireClaimed("mark conflicted");
        this.lastError = truncateError(lastError);
        status = AuditOutboxStatus.FAILED;
        failedAt = now;
        releaseClaim();
    }

    /** Whether this row is in a durable failed state awaiting authenticated redrive. */
    public boolean isAwaitingRedrive() {
        return status == AuditOutboxStatus.FAILED;
    }

    /**
     * FAILED back to PENDING for an authenticated redrive.
     *
     * <p>Resets the attempt budget and clears the failure markers, but leaves
     * {@code eventId}, {@code idempotencyKey}, {@code occurredAt}, {@code action},
     * {@code outcome} and {@code payload} untouched: a redrive <b>redelivers the same
     * event</b>, it never creates a new one. That is what makes redelivery converge on
     * one final record instead of appending a second.
     *
     * @return false when the row was not FAILED, so repeating a redrive is a no-op
     */
    public boolean reopenForRedrive(Instant now) {
        if (status != AuditOutboxStatus.FAILED) {
            return false;
        }
        status = AuditOutboxStatus.PENDING;
        attemptCount = 0;
        nextAttemptAt = now;
        failedAt = null;
        lastError = null;
        redriveCount++;
        releaseClaim();
        return true;
    }

    private void requireClaimed(String action) {
        if (status != AuditOutboxStatus.CLAIMED) {
            throw new IllegalStateException(
                    "cannot " + action + " an audit outbox record in status " + status);
        }
    }

    private void releaseClaim() {
        claimedAt = null;
        claimedBy = null;
    }

    private static String truncateError(String error) {
        if (error == null || error.isBlank()) {
            return null;
        }
        return error.length() <= MAX_LAST_ERROR_LENGTH
                ? error
                : error.substring(0, MAX_LAST_ERROR_LENGTH);
    }

    public UUID id() {
        return id;
    }

    public UUID eventId() {
        return eventId;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public UUID actorUserId() {
        return actorUserId;
    }

    public UUID targetUserId() {
        return targetUserId;
    }

    public AuditAction action() {
        return action;
    }

    public AuditOutcome outcome() {
        return outcome;
    }

    public Instant occurredAt() {
        return occurredAt;
    }

    public String correlationId() {
        return correlationId;
    }

    public AuditOutboxStatus status() {
        return status;
    }

    public int attemptCount() {
        return attemptCount;
    }

    public Instant nextAttemptAt() {
        return nextAttemptAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant deliveredAt() {
        return deliveredAt;
    }

    public Instant claimedAt() {
        return claimedAt;
    }

    public String claimedBy() {
        return claimedBy;
    }

    public String lastError() {
        return lastError;
    }

    public Instant failedAt() {
        return failedAt;
    }

    public int redriveCount() {
        return redriveCount;
    }

    public String contentDigest() {
        return contentDigest;
    }

    /** Never includes the payload. */
    @Override
    public String toString() {
        return "AuditOutbox[eventId=" + eventId
                + ", action=" + action
                + ", status=" + status
                + ", attemptCount=" + attemptCount + ']';
    }
}

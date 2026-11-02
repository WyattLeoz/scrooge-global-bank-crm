package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Appends audit events to the delivery journal, inside the transaction that earned them.
 *
 * <p>The one way a {@link AuditOutbox} row is created in production. A business change and
 * its pending audit record must commit together, so this service never opens a transaction
 * of its own for the ordinary path: it joins the caller's.
 *
 * <h2>Two boundaries, two methods</h2>
 *
 * <p>{@link #append} is {@link Propagation#MANDATORY}. A caller that forgot to open a
 * business transaction would otherwise get {@code REQUIRED}'s silent new transaction and
 * commit an audit record on its own, which breaks atomicity in the one direction no test
 * notices - the audit row survives a business change that never committed. MANDATORY turns
 * that into {@code IllegalTransactionStateException} at the first call. It surfaces as 500
 * rather than 409, which is right: it is a programming error, not a client error.
 *
 * <p>{@link #appendWithoutBusinessChange} is {@link Propagation#REQUIRES_NEW}, for the
 * denied and failed outcomes that have no committing business transaction. A denial is
 * often discovered inside the final pre-commit authorization recheck, and a participating
 * transaction's audit row would be swept away by the caller's rollback. A physically
 * separate transaction commits even while the outer one is already rollback-only, which is
 * exactly the property required. Two costs ride along: it holds a second pooled connection
 * while the outer transaction is suspended, against a pool deliberately tuned with a 250 ms
 * {@code connection-timeout}; and it cannot see the outer transaction's uncommitted rows, so
 * any {@code crm_user} it references must already be committed. Both are satisfied on the
 * denial path, where the actor is an existing user, and both are reasons to prefer call
 * sites that are not already inside a transaction.
 *
 * <p>The outcome guard is one-sided on purpose. {@code appendWithoutBusinessChange} rejects
 * {@link AuditOutcome#SUCCEEDED}, because a succeeded outcome by definition has a committing
 * business transaction to join. {@link #append} accepts every outcome, because a committed
 * business change can legitimately carry a {@code FAILED} one - a rejected email change
 * marks the request failed while still committing the release of its unverified reservation.
 * Rejecting non-SUCCEEDED here would block that.
 *
 * <h2>What makes a retry the same operation</h2>
 *
 * <p>A second call under one {@link AuditIdempotencyKey} returns the record the first call
 * committed, and a call whose content differs is refused. The comparison is the content
 * digest, but it cannot be compared as stored: {@link AuditEvent#contentDigest()} folds in
 * the occurrence time and the correlation ID, and both legitimately differ between a first
 * attempt and a replay, so comparing stored digests would report every honest retry as a
 * conflict. {@link #requireMatchingContent} therefore recomputes the digest with the stored
 * row's occurrence time and correlation ID substituted in, leaving action, outcome, actor,
 * target and payload as the only things that can differ.
 *
 * <p>That keeps the persisted {@code payload} out of the comparison entirely, which matters:
 * the column is jsonb and PostgreSQL reorders object keys and re-renders separators, so a
 * comparison against the stored value would report a legitimate retry as a conflict. It also
 * covers five identity fields in one comparison rather than five that a future field could
 * be forgotten from.
 *
 * <p>The comparison is against the original writer's JSON bytes, so
 * {@link AuditChangeSet#asJson()}'s rendering is part of the persisted format: changing it
 * would make retries in flight across that deployment look like conflicts. The alternative -
 * comparing scalars in Java and the payload through a native {@code payload = cast(? as
 * jsonb)} predicate - is immune to that, and is rejected here because a native query forces
 * Hibernate to flush the whole persistence context before executing, which would make a
 * business constraint violation surface from inside an audit append.
 *
 * <h2>Why the insert is flushed</h2>
 *
 * <p>{@code saveAndFlush} rather than {@code save}, so a unique or foreign-key violation
 * surfaces at the append rather than at some later commit. That is what makes the required
 * behaviour attributable: if the local outbox insert fails, the local transaction does not
 * commit the business change and the request returns failure. Two consequences follow. The
 * flush is whole-persistence-context, so a pending <em>business</em> violation can now
 * surface from this call. And Hibernate does not reorder inserts, so a {@code crm_user} row
 * this event references must already have been saved - saving it afterwards in the same
 * transaction would order the {@code audit_outbox} insert first and trip a foreign key that
 * is not deferrable.
 *
 * <h2>Concurrent first attempts</h2>
 *
 * <p>Two genuinely concurrent first attempts under one key both read nothing, both insert,
 * and one takes a constraint violation. That transaction is then rollback-only and cannot
 * re-read to return the winner's row, so the losing request fails and the caller's retry
 * converges through the pre-check above. No lock mode prevents this: {@code FOR UPDATE} on a
 * row that does not exist locks nothing, and PostgreSQL has no gap locking, so
 * {@code uq_audit_outbox_idempotency_key} is the guard by design. An
 * {@code insert ... on conflict do nothing} would let the loser converge in place, and is
 * rejected because it means hand-maintaining every column of a native statement alongside
 * the entity mapping. The violation is deliberately not caught here - it is a
 * {@code org.springframework.dao} type, which the layering rules keep out of this package.
 *
 * <h2>What this service does not decide</h2>
 *
 * <p>It cannot enforce the rule that a no-op update emits no audit event, and does not try.
 * An empty payload is not a no-op: login, logout, password change and MFA recovery are
 * occurrence events that carry {@link AuditPayload#empty()}. The rule lives where the diff
 * is computed - {@link AuditChange} refuses a change whose before and after are equal, and
 * {@link AuditChangeSet#isEmpty()} is the caller's signal not to call this service at all.
 */
@Service
public class AuditAppendService {

    private final AuditOutboxRepository outbox;
    private final Clock clock;

    public AuditAppendService(AuditOutboxRepository outbox, Clock clock) {
        this.outbox = outbox;
        this.clock = clock;
    }

    /**
     * Appends an event in the caller's business transaction, or returns the record an
     * earlier attempt under the same key already committed.
     *
     * <p>The parameter list mirrors
     * {@link AuditEvent#of(UUID, AuditAction, AuditOutcome, UUID, UUID, Instant, CorrelationId, AuditPayload)}
     * minus the two values this service owns, the event ID and the occurrence time.
     * {@code actorUserId} and {@code targetUserId} are adjacent and both nullable, so a swap
     * is silent; a parameter object was considered, on the precedent of
     * {@link AuditIdempotencyKey#forSession} taking a whole {@link SessionIdentity} so its
     * components cannot be reordered, and rejected because {@code AuditEvent.of} already
     * exposes the identical shape and a new type would guard one call site while leaving the
     * other open.
     *
     * @param actorUserId null for a system-originated event such as a scheduled reconciliation
     * @param targetUserId null when the event concerns no single user
     * @return the managed record, never the detached instance this service constructed
     * @throws AuditAppendConflictException if the key already holds different content
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuditOutbox append(
            AuditIdempotencyKey idempotencyKey,
            AuditAction action,
            AuditOutcome outcome,
            UUID actorUserId,
            UUID targetUserId,
            CorrelationId correlationId,
            AuditPayload payload) {

        Instant now = clock.instant();
        return appendInCurrentTransaction(
                idempotencyKey, action, outcome, actorUserId, targetUserId, now, now, correlationId, null, payload);
    }

    /**
     * Appends an event dated by what happened rather than by when this service ran, in the
     * caller's business transaction.
     *
     * <p>Exists for {@link AuditAction#LOGIN_SUCCEEDED}. The confirmed definition dates a CRM
     * login at the token's original {@code auth_time}, although the session that makes it a CRM
     * login is established later, by the first protected request. Every other event is dated by
     * this service's clock through {@link #append}.
     *
     * <p>The record's creation time still comes from the clock. Its dispatch eligibility is the
     * occurrence time, which is in the past, so it is dispatchable the instant this commits.
     *
     * @param occurredAt stored to the microsecond, as TIMESTAMPTZ holds it
     * @throws AuditAppendConflictException if the key already holds different content
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuditOutbox appendOccurredAt(
            AuditIdempotencyKey idempotencyKey,
            AuditAction action,
            AuditOutcome outcome,
            UUID actorUserId,
            UUID targetUserId,
            Instant occurredAt,
            CorrelationId correlationId,
            AuditPayload payload) {

        return appendInCurrentTransaction(idempotencyKey, action, outcome, actorUserId, targetUserId,
                occurredAt, clock.instant(), correlationId, null, payload);
    }

    /**
     * As {@link #appendOccurredAt(AuditIdempotencyKey, AuditAction, AuditOutcome, UUID, UUID, Instant,
     * CorrelationId, AuditPayload)}, for an event that says why with a reason code.
     *
     * <p>Exists for {@link AuditAction#LOGIN_FAILED}, dated at Cognito's evaluation of the attempt,
     * and {@link AuditAction#SESSION_ENDED}, dated at the session's true end rather than at the
     * sweep that noticed it.
     *
     * @param reasonCode an uppercase code such as {@code PASSWORD_INCORRECT}; part of the content a
     *        replay must match
     * @throws AuditAppendConflictException if the key already holds different content
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuditOutbox appendOccurredAt(
            AuditIdempotencyKey idempotencyKey,
            AuditAction action,
            AuditOutcome outcome,
            UUID actorUserId,
            UUID targetUserId,
            Instant occurredAt,
            CorrelationId correlationId,
            String reasonCode,
            AuditPayload payload) {

        Objects.requireNonNull(reasonCode, "reasonCode must not be null");
        return appendInCurrentTransaction(idempotencyKey, action, outcome, actorUserId, targetUserId,
                occurredAt, clock.instant(), correlationId, reasonCode, payload);
    }

    /**
     * Appends a denied or failed outcome in its own transaction, so it survives the rollback
     * of whatever observed it.
     *
     * @throws IllegalArgumentException for a {@link AuditOutcome#SUCCEEDED} outcome, which
     *         has a business transaction to join and must use {@link #append} instead
     * @throws AuditAppendConflictException if the key already holds different content
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuditOutbox appendWithoutBusinessChange(
            AuditIdempotencyKey idempotencyKey,
            AuditAction action,
            AuditOutcome outcome,
            UUID actorUserId,
            UUID targetUserId,
            CorrelationId correlationId,
            AuditPayload payload) {

        Objects.requireNonNull(outcome, "outcome must not be null");
        if (outcome.changedState()) {
            throw new IllegalArgumentException(
                    "a succeeded outcome must be appended in its business transaction, not a separate one");
        }
        Instant now = clock.instant();
        return appendInCurrentTransaction(
                idempotencyKey, action, outcome, actorUserId, targetUserId, now, now, correlationId, null, payload);
    }

    /**
     * Not annotated, and must not be: it is reached only through the two methods above, and
     * a proxy ignores {@code @Transactional} on a self-invocation anyway, so an annotation
     * here would read as a guarantee it could not give.
     */
    private AuditOutbox appendInCurrentTransaction(
            AuditIdempotencyKey idempotencyKey,
            AuditAction action,
            AuditOutcome outcome,
            UUID actorUserId,
            UUID targetUserId,
            Instant occurredAt,
            Instant createdAt,
            CorrelationId correlationId,
            String reasonCode,
            AuditPayload payload) {

        Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(correlationId, "correlationId must not be null");
        Objects.requireNonNull(payload, "payload must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        // actorUserId and targetUserId are legitimately absent: a system-originated event has
        // no actor, and an event may concern no single user.

        Optional<AuditOutbox> existing = outbox.findByIdempotencyKey(idempotencyKey.value());
        if (existing.isPresent()) {
            AuditOutbox recorded = existing.get();
            requireMatchingContent(recorded, action, outcome, actorUserId, targetUserId, reasonCode, payload);
            // Deliberately no fresh event ID and no fresh digest. The retry must converge on
            // the stored event ID, because that is what the final audit store keys on.
            return recorded;
        }

        // Truncated to microseconds because TIMESTAMPTZ stores microseconds. An untruncated
        // nanosecond would be silently dropped on write, and requireMatchingContent
        // recomputes the digest from the reloaded value - so an honest retry would produce a
        // different digest and be refused as a conflict, on whichever platforms the clock
        // happens to offer nanosecond precision.
        Instant occurred = occurredAt.truncatedTo(ChronoUnit.MICROS);
        Instant created = createdAt.truncatedTo(ChronoUnit.MICROS);

        AuditEvent event = AuditEvent.of(
                UUID.randomUUID(), action, outcome, actorUserId, targetUserId, occurred, correlationId, reasonCode,
                payload);

        // An ordinary append passes one clock reading as both times, so they cannot disagree.
        // AuditOutbox.pending makes nextAttemptAt the occurrence time, so the row is
        // dispatchable the instant this transaction commits.
        return outbox.saveAndFlush(AuditOutbox.pending(event, idempotencyKey, created));
    }

    /**
     * Refuses a replay whose content differs from the record already committed.
     *
     * <p>The occurrence time and correlation ID come from the stored row precisely so that
     * they cannot cause a false conflict: both are per-attempt values that the digest folds
     * in, and the first attempt's are the authoritative ones. The event ID is passed through
     * for readability only - {@link AuditEvent#of} excludes it from the digest by
     * construction, because the whole point is to compare content <em>for</em> a given
     * identifier.
     *
     * <p>The stored jsonb payload is never read. PostgreSQL normalises it, so comparing
     * against it would refuse legitimate retries; the incoming payload is re-digested
     * instead, which works because {@link AuditChangeSet#asJson()} is deterministic.
     */
    private static void requireMatchingContent(
            AuditOutbox existing,
            AuditAction action,
            AuditOutcome outcome,
            UUID actorUserId,
            UUID targetUserId,
            String reasonCode,
            AuditPayload payload) {

        AuditEvent asIfFirstAttempt = AuditEvent.of(
                existing.eventId(),
                action,
                outcome,
                actorUserId,
                targetUserId,
                existing.occurredAt(),
                new CorrelationId(existing.correlationId()),
                reasonCode,
                payload);

        if (!asIfFirstAttempt.contentDigest().equals(existing.contentDigest())) {
            throw new AuditAppendConflictException(action, existing.eventId());
        }
    }
}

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

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The short transactions around one audit delivery: claim, recover and settle.
 *
 * <p>A separate bean from {@link AuditDispatchService} so that each method gets its own
 * transactional proxy. Were these methods on the orchestrator, calling them from
 * {@code dispatchBatch} would be a self-invocation and {@code @Transactional} would silently
 * not apply.
 *
 * <p><b>No transaction spans a delivery.</b> A delivery call may take up to
 * {@code AuditProperties.MAX_DELIVERY_CALL}, and the connection pool it would pin is the one
 * every authorisation check shares under a 250 ms connection timeout. Ownership of a claimed
 * record is therefore carried by its committed {@code claimed_by} token, not by a held row lock,
 * and settlement re-locks the row and checks that token before changing anything.
 *
 * <p>{@code last_error} only ever receives one of the fixed codes below, never exception text
 * or a provider response: the column is operational and must not carry audit content.
 */
@Service
public class AuditOutboxClaimService {

    static final String CLAIM_EXPIRED = "DISPATCHER_CLAIM_EXPIRED";
    static final String FINAL_STORE_UNAVAILABLE = "FINAL_STORE_UNAVAILABLE";
    static final String FINAL_STORE_CONFLICT = "FINAL_STORE_CONFLICT";
    static final String DELIVERY_ERROR = "DELIVERY_ERROR";

    private final AuditOutboxRepository outbox;
    private final AuditDispatchPolicy policy;
    private final Clock clock;

    public AuditOutboxClaimService(AuditOutboxRepository outbox, AuditDispatchPolicy policy, Clock clock) {
        this.outbox = outbox;
        this.policy = policy;
        this.clock = clock;
    }

    /**
     * Settles claims left behind by a dispatcher that died, as failed attempts.
     *
     * <p>Not a re-claim. {@link AuditOutbox#claim} already counted the attempt the dead
     * dispatcher was making, so the crash has spent it: a record with budget left returns to
     * PENDING with backoff, and one on its last attempt goes to FAILED. Claiming it again
     * directly would grant a fourth automatic attempt and break the confirmed three-attempt
     * rule. A dispatcher that crashed <em>after</em> the final store accepted the event is
     * recovered the same way; the redelivery answers {@code ALREADY_PRESENT} and converges on
     * the one final record.
     *
     * @return the recovered event IDs, each mapped to {@link AuditSettlement#RETRY_SCHEDULED}
     *         or {@link AuditSettlement#FAILED}
     */
    @Transactional
    public Map<UUID, AuditSettlement> recoverStaleClaims() {
        Instant now = now();
        Map<UUID, AuditSettlement> recovered = new LinkedHashMap<>();
        for (AuditOutbox stale : outbox.lockStaleClaims(policy.staleClaimCutoff(now), policy.batchSize())) {
            recovered.put(stale.eventId(), failAttempt(stale, CLAIM_EXPIRED, now));
        }
        return recovered;
    }

    /**
     * Takes ownership of one batch of dispatchable records.
     *
     * <p>{@code SKIP LOCKED} in the underlying query is what lets concurrent dispatchers each
     * take a different batch instead of queueing behind one another. The claim commits when
     * this method returns, releasing the row locks before any delivery starts.
     *
     * @return the claimed records, detached once the transaction commits
     */
    @Transactional
    public List<AuditOutbox> claimBatch(String claimToken) {
        Instant now = now();
        List<AuditOutbox> batch = outbox.lockDispatchableBatch(now, policy.batchSize());
        for (AuditOutbox record : batch) {
            record.claim(claimToken, now);
        }
        return batch;
    }

    /**
     * Applies what the final store reported, if this dispatcher still owns the claim.
     *
     * <p>{@link AuditSettlement#SKIPPED} when it does not: the claim went stale and
     * {@link #recoverStaleClaims} already accounted for the attempt. Settling anyway would let
     * a slow dispatcher mark delivered, or fail, a record a sibling is now responsible for.
     */
    @Transactional
    public AuditSettlement settle(UUID eventId, String claimToken, AuditDeliveryOutcome outcome) {
        Objects.requireNonNull(outcome, "outcome must not be null");
        Optional<AuditOutbox> owned = ownedClaim(eventId, claimToken);
        if (owned.isEmpty()) {
            return AuditSettlement.SKIPPED;
        }
        AuditOutbox record = owned.get();
        Instant now = now();
        return switch (outcome) {
            case ACCEPTED, ALREADY_PRESENT -> {
                // Only after the store confirmed durable acceptance, never on the attempt alone.
                record.markDelivered(now);
                yield AuditSettlement.DELIVERED;
            }
            case CONFLICTED -> {
                record.markConflicted(FINAL_STORE_CONFLICT, now);
                yield AuditSettlement.CONFLICTED;
            }
            case UNAVAILABLE -> failAttempt(record, FINAL_STORE_UNAVAILABLE, now);
        };
    }

    /**
     * Settles a delivery that threw instead of reporting an outcome - a rehydration failure or
     * an adapter defect. Counted as a failed attempt so the record cannot sit claimed until the
     * claim timeout, and so a record that always throws still exhausts its budget.
     */
    @Transactional
    public AuditSettlement settleAfterError(UUID eventId, String claimToken) {
        Instant now = now();
        return ownedClaim(eventId, claimToken)
                .map(record -> failAttempt(record, DELIVERY_ERROR, now))
                .orElse(AuditSettlement.SKIPPED);
    }

    private Optional<AuditOutbox> ownedClaim(UUID eventId, String claimToken) {
        return outbox.findByEventIdForUpdate(eventId)
                .filter(record -> record.status() == AuditOutboxStatus.CLAIMED
                        && claimToken.equals(record.claimedBy()));
    }

    private AuditSettlement failAttempt(AuditOutbox record, String code, Instant now) {
        record.afterFailedAttempt(policy, code, now);
        return record.isAwaitingRedrive() ? AuditSettlement.FAILED : AuditSettlement.RETRY_SCHEDULED;
    }

    /**
     * Microseconds, matching TIMESTAMPTZ, so a claim time compared against a stale cutoff in
     * SQL is the same instant this service recorded.
     */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}

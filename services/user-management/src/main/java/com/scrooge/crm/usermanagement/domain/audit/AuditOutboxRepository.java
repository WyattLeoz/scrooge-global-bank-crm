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

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuditOutboxRepository extends JpaRepository<AuditOutbox, UUID> {

    /**
     * One batch of dispatchable records, locked so concurrent dispatchers cannot
     * claim the same row.
     *
     * <p>Native because {@code SKIP LOCKED} is the entire point and neither
     * {@code @Lock(PESSIMISTIC_WRITE)} nor a derived query emits it. With a plain
     * {@code FOR UPDATE}, a second worker <em>blocks</em> on the first worker's batch
     * instead of moving past it - a failure mode that a single-threaded test would
     * never reveal, which is why {@code AuditDispatchConcurrencyIT} asserts on it
     * directly.
     *
     * <p>FAILED rows are excluded deliberately: an exhausted record is released only
     * by an authenticated redrive, never by the scheduler.
     *
     * <p>Ordered by occurrence so the journal drains oldest-first, with created_at and
     * id as tiebreakers to keep the order total and the batch deterministic.
     */
    @Query(value = """
            select * from audit_outbox
            where status = 'PENDING'
              and next_attempt_at <= :now
            order by occurred_at, created_at, id
            limit :batchSize
            for update skip locked
            """, nativeQuery = true)
    List<AuditOutbox> lockDispatchableBatch(@Param("now") Instant now, @Param("batchSize") int batchSize);

    /**
     * Records a crashed dispatcher left CLAIMED past the claim timeout.
     *
     * <p>Served by {@code ix_audit_outbox_stale_claim}; V2's
     * {@code ix_audit_outbox_dispatch} is partial on PENDING and FAILED and cannot
     * cover a CLAIMED scan.
     */
    @Query(value = """
            select * from audit_outbox
            where status = 'CLAIMED'
              and claimed_at <= :staleBefore
            order by claimed_at, id
            limit :batchSize
            for update skip locked
            """, nativeQuery = true)
    List<AuditOutbox> lockStaleClaims(
            @Param("staleBefore") Instant staleBefore, @Param("batchSize") int batchSize);

    Optional<AuditOutbox> findByEventId(UUID eventId);

    /**
     * A redrive target, locked so two administrators cannot redrive one event at the
     * same time and spend its fresh attempt budget twice.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from AuditOutbox o where o.eventId = :eventId")
    Optional<AuditOutbox> findByEventIdForUpdate(@Param("eventId") UUID eventId);

    Optional<AuditOutbox> findByIdempotencyKey(String idempotencyKey);

    /**
     * The operational alert and redrive worklist, oldest failure first. Served by the
     * FAILED half of {@code ix_audit_outbox_dispatch}.
     */
    @Query("select o from AuditOutbox o where o.status = 'FAILED' order by o.failedAt asc")
    List<AuditOutbox> findAwaitingRedrive(Pageable pageable);

    long countByStatus(AuditOutboxStatus status);
}

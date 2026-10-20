package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IdentityCommandOutboxRepository extends JpaRepository<IdentityCommandOutbox, UUID> {

    Optional<IdentityCommandOutbox> findFirstByUserIdAndCommandTypeOrderByUserSequenceDesc(UUID userId, IdentityCommandType commandType);

    Optional<IdentityCommandOutbox> findByIdempotencyKey(String idempotencyKey);

    /**
     * One batch of due commands, locked so concurrent dispatchers cannot claim the same row.
     *
     * <p>Native because {@code SKIP LOCKED} is the point: with a plain {@code FOR UPDATE} a second
     * dispatcher would queue behind the first's batch instead of moving past it.
     *
     * <p>The {@code not exists} predicate keeps each user's commands in commit order: a command
     * waits while a PENDING or CLAIMED command earlier in the same user's sequence exists -
     * including one still backing off - so a provider never sees an enable before the disable it
     * follows, or a disable before the profile exists. COMPLETED and FAILED commands never block.
     *
     * <p>Ordered by {@code user_sequence}, never {@code created_at}: a creation time is read before
     * its transaction commits, so a later-committing transaction can hold an earlier time, and
     * commands enqueued in one transaction share one. The sequence is allocated under the user row
     * lock, so its order is commit order. Served by {@code uq_identity_command_outbox_user_sequence}.
     * The outer {@code order by} only spreads a batch fairly across users.
     */
    @Query(value = """
            select * from identity_command_outbox c
            where c.status = 'PENDING'
              and c.next_attempt_at <= :now
              and not exists (
                  select 1 from identity_command_outbox older
                  where older.user_id = c.user_id
                    and older.status in ('PENDING', 'CLAIMED')
                    and older.user_sequence < c.user_sequence)
            order by c.created_at, c.id
            limit :batchSize
            for update of c skip locked
            """, nativeQuery = true)
    List<IdentityCommandOutbox> lockDispatchableBatch(@Param("now") Instant now, @Param("batchSize") int batchSize);

    /** Commands a crashed dispatcher left CLAIMED past the claim timeout. Served by {@code ix_identity_command_outbox_stale_claim}. */
    @Query(value = """
            select * from identity_command_outbox
            where status = 'CLAIMED'
              and claimed_at <= :staleBefore
            order by claimed_at, id
            limit :batchSize
            for update skip locked
            """, nativeQuery = true)
    List<IdentityCommandOutbox> lockStaleClaims(@Param("staleBefore") Instant staleBefore, @Param("batchSize") int batchSize);

    /** The row a settlement re-locks before checking that its batch still owns the claim. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from IdentityCommandOutbox c where c.id = :id")
    Optional<IdentityCommandOutbox> findByIdForUpdate(@Param("id") UUID id);

    long countByStatus(IdentityCommandStatus status);

    /** Pending commands that have spent at least {@code attempts} attempts: the overdue alert signal. */
    @Query("""
            select count(c) from IdentityCommandOutbox c
            where c.status = com.scrooge.crm.usermanagement.domain.identity.IdentityCommandStatus.PENDING
              and c.attemptCount >= :attempts
            """)
    long countPendingWithAttemptsAtLeast(@Param("attempts") int attempts);
}

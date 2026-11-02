package com.scrooge.crm.clientrequest.domain.mailbox;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MailIntakeItemRepository extends JpaRepository<MailIntakeItem, String> {

    /**
     * Records the message as queued, or queues it again when an earlier delivery never finished and has waited past
     * {@code staleBefore}, at most {@code maxEnqueues} times in all. Returns 1 when the caller should send it, 0 when
     * another sync already has it or it is finished. One statement, so two syncs racing on the same message never both win.
     */
    @Modifying
    @Query(nativeQuery = true, value = """
        INSERT INTO mail_intake_item (gmail_message_id, agent_id, enqueued_at, enqueue_count)
        VALUES (:id, :agentId, :now, 1)
        ON CONFLICT (gmail_message_id) DO UPDATE SET enqueued_at = EXCLUDED.enqueued_at,
            enqueue_count = mail_intake_item.enqueue_count + 1
        WHERE mail_intake_item.finished_at IS NULL AND mail_intake_item.enqueued_at < :staleBefore
            AND mail_intake_item.enqueue_count < :maxEnqueues
        """)
    int claim(@Param("id") String gmailMessageId, @Param("agentId") String agentId, @Param("now") Instant now,
              @Param("staleBefore") Instant staleBefore, @Param("maxEnqueues") int maxEnqueues);

    @Modifying
    @Query(nativeQuery = true, value = """
        UPDATE mail_intake_item SET finished_at = :now, outcome = :outcome
        WHERE gmail_message_id = :id AND finished_at IS NULL
        """)
    int finish(@Param("id") String gmailMessageId, @Param("outcome") String outcome, @Param("now") Instant now);

    /**
     * Postgres's transaction-scoped advisory lock: true for the one transaction that gets it, released when it ends.
     * Every task runs the 5-minute sync; this lets only one of them do it at a time.
     */
    @Query(nativeQuery = true, value = "SELECT pg_try_advisory_xact_lock(:space, :key)")
    boolean tryTransactionLock(@Param("space") int space, @Param("key") int key);
}

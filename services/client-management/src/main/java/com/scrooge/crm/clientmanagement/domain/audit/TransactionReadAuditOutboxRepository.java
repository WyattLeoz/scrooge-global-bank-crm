package com.scrooge.crm.clientmanagement.domain.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransactionReadAuditOutboxRepository extends JpaRepository<TransactionReadAuditOutbox, UUID> {

    List<TransactionReadAuditOutbox> findByClientIdOrderByOccurredAtAsc(UUID clientId);

    /** Pending rows whose next delivery attempt is due, oldest first (dispatcher work queue). */
    List<TransactionReadAuditOutbox> findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
        AccountAuditDeliveryStatus deliveryStatus,
        Instant availableAt
    );

    /** Retained terminal failures available for operator redrive. */
    List<TransactionReadAuditOutbox> findByDeliveryStatusOrderByOccurredAtAsc(AccountAuditDeliveryStatus deliveryStatus);
}

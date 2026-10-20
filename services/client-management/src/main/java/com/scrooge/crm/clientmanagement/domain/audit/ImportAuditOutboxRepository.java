package com.scrooge.crm.clientmanagement.domain.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ImportAuditOutboxRepository extends JpaRepository<ImportAuditOutbox, UUID> {

    /** Pending rows whose next delivery attempt is due, oldest first (dispatcher work queue). */
    List<ImportAuditOutbox> findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
        AccountAuditDeliveryStatus deliveryStatus, Instant availableAt);

    /** Retained terminal failures available for operator redrive. */
    List<ImportAuditOutbox> findByDeliveryStatusOrderByOccurredAtAsc(AccountAuditDeliveryStatus deliveryStatus);

    List<ImportAuditOutbox> findByRunId(UUID runId);
}

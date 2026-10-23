package com.scrooge.crm.clientmanagement.domain.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.NoRepositoryBean;

/** The delivery work queues shared by every {@link AuditDeliveryOutbox} table. */
@NoRepositoryBean
public interface AuditDeliveryOutboxRepository<T extends AuditDeliveryOutbox> extends JpaRepository<T, UUID> {

    /** Pending rows whose next delivery attempt is due, oldest first (dispatcher work queue). */
    List<T> findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
        AccountAuditDeliveryStatus deliveryStatus,
        Instant availableAt
    );

    /** Retained terminal failures available for operator redrive. */
    List<T> findByDeliveryStatusOrderByOccurredAtAsc(AccountAuditDeliveryStatus deliveryStatus);
}

package com.scrooge.crm.clientmanagement.domain.audit;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountAuditOutboxRepository extends JpaRepository<AccountAuditOutbox, UUID> {

    /**
     * Account-creation idempotency lookup, preserving the Account Management
     * {@code (operation, action, actor)} uniqueness.
     */
    Optional<AccountAuditOutbox> findByOperationIdAndActionAndActorId(
        String operationId,
        String action,
        String actorId
    );

    List<AccountAuditOutbox> findByAccountIdOrderByOccurredAtAsc(UUID accountId);

    /** Pending rows whose next delivery attempt is due, oldest first (dispatcher work queue). */
    List<AccountAuditOutbox> findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
        AccountAuditDeliveryStatus deliveryStatus,
        Instant availableAt
    );

    /** Retained terminal failures available for operator redrive. */
    List<AccountAuditOutbox> findByDeliveryStatusOrderByOccurredAtAsc(AccountAuditDeliveryStatus deliveryStatus);

    @Query("select count(e) from AccountAuditOutbox e where e.deliveryStatus = :status")
    long countByDeliveryStatus(@Param("status") AccountAuditDeliveryStatus status);
}

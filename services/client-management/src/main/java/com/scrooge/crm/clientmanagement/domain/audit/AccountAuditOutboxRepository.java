package com.scrooge.crm.clientmanagement.domain.audit;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountAuditOutboxRepository extends AuditDeliveryOutboxRepository<AccountAuditOutbox> {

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

    @Query("select count(e) from AccountAuditOutbox e where e.deliveryStatus = :status")
    long countByDeliveryStatus(@Param("status") AccountAuditDeliveryStatus status);
}

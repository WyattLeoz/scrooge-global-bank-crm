package com.scrooge.crm.clientmanagement.domain.audit;

import java.util.List;
import java.util.UUID;

public interface TransactionReadAuditOutboxRepository extends AuditDeliveryOutboxRepository<TransactionReadAuditOutbox> {

    List<TransactionReadAuditOutbox> findByClientIdOrderByOccurredAtAsc(UUID clientId);
}

package com.scrooge.crm.clientmanagement.domain.audit;

import java.util.List;
import java.util.UUID;

public interface ImportAuditOutboxRepository extends AuditDeliveryOutboxRepository<ImportAuditOutbox> {

    List<ImportAuditOutbox> findByRunId(UUID runId);
}

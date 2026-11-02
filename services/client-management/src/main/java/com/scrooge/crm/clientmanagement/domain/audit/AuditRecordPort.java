package com.scrooge.crm.clientmanagement.domain.audit;

import java.util.Optional;
import java.util.UUID;

/** Reads back a client audit event this service recorded, with its encrypted change data. */
public interface AuditRecordPort {

    Optional<AuditEvent> find(String legalEntityId, UUID eventId);
}

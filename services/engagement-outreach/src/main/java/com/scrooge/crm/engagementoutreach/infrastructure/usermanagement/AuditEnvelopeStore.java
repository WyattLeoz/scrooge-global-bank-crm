package com.scrooge.crm.engagementoutreach.infrastructure.usermanagement;

import java.util.UUID;
import java.util.function.Supplier;

/** Commits an immutable encrypted request before any HTTP delivery can begin. */
public interface AuditEnvelopeStore {
    String getOrCreate(UUID eventId, Supplier<String> envelope);
}

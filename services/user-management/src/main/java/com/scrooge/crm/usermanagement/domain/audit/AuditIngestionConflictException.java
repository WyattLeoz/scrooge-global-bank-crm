package com.scrooge.crm.usermanagement.domain.audit;

import java.util.UUID;

/** A different immutable event already owns the supplied event ID. */
public final class AuditIngestionConflictException extends RuntimeException {
    public AuditIngestionConflictException(UUID eventId) {
        super("audit event conflicts with stored event: " + eventId);
    }
}

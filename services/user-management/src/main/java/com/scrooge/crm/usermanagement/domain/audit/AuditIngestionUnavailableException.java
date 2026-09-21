package com.scrooge.crm.usermanagement.domain.audit;

/** The canonical store could not durably decide an ingestion attempt. */
public final class AuditIngestionUnavailableException extends RuntimeException {
    public AuditIngestionUnavailableException() {
        super("audit store unavailable");
    }
}

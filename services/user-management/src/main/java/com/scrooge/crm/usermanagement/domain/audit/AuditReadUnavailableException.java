package com.scrooge.crm.usermanagement.domain.audit;

/** A final audit-store read failed; callers should retry rather than treat it as a domain conflict. */
public final class AuditReadUnavailableException extends IllegalStateException {
    public AuditReadUnavailableException(Throwable cause) {
        super("audit store unavailable", cause);
    }
}

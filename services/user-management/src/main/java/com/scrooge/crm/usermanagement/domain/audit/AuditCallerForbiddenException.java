package com.scrooge.crm.usermanagement.domain.audit;

/** An authenticated machine attempted to use another service's filtered audit view. */
public final class AuditCallerForbiddenException extends RuntimeException {
    public AuditCallerForbiddenException() {
        super("caller is not permitted to read client audit activity");
    }
}

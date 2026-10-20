package com.scrooge.crm.clientmanagement.domain.audit;

public interface AuthorizationAuditOutboxPort {

    void append(AuthorizationAuditEvent event);
}

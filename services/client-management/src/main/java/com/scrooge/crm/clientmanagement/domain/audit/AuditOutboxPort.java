package com.scrooge.crm.clientmanagement.domain.audit;

public interface AuditOutboxPort {

    void append(AuditEvent event);
}

package com.scrooge.crm.clientmanagement.domain;

public interface AuditOutboxPort {

    void append(AuditEvent event);
}

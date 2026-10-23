package com.scrooge.crm.usermanagement.domain.audit;


public enum AuditOutboxStatus {
    PENDING,
    CLAIMED,
    DELIVERED,
    FAILED
}

package com.scrooge.crm.usermanagement.domain;

public enum AuditOutboxStatus {
    PENDING,
    CLAIMED,
    DELIVERED,
    FAILED
}

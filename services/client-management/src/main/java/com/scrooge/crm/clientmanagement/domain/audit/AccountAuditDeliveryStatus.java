package com.scrooge.crm.clientmanagement.domain.audit;

/**
 * Delivery state of an account audit-outbox record, ported from Account Management.
 */
public enum AccountAuditDeliveryStatus {
    PENDING,
    DELIVERED,
    FAILED
}

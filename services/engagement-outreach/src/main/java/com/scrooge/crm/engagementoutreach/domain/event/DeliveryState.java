package com.scrooge.crm.engagementoutreach.domain.event;

/** Per-subscriber delivery state. FAILED is the dead letter. */
public enum DeliveryState {
    PENDING, IN_PROGRESS, DELIVERED, FAILED
}

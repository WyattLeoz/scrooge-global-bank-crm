package com.scrooge.crm.engagementoutreach.domain.workflow;

import java.util.UUID;

/**
 * Delivery transport only. Status is never successful contact. UNKNOWN must not be auto-retried.
 */
public interface EmailDeliveryPort {
    enum Status {
        QUEUED,
        CAPTURED,
        ACCEPTED,
        DELIVERED,
        FAILED,
        UNKNOWN
    }

    record Message(
            UUID logicalId,
            String recipient,
            String sender,
            String replyTo,
            String subject,
            String body) {}

    record Receipt(Status status, String providerId) {}

    Receipt send(Message message);
}

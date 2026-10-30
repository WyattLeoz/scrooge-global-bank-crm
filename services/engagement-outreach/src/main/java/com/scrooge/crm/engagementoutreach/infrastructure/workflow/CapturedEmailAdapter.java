package com.scrooge.crm.engagementoutreach.infrastructure.workflow;

import com.scrooge.crm.engagementoutreach.domain.workflow.EmailDeliveryPort;

import org.springframework.stereotype.Component;

/**
 * The only wired transport. The run's transaction persists the captured text and unique logical ID.
 */
@Component
public class CapturedEmailAdapter implements EmailDeliveryPort {
    public Receipt send(Message message) {
        return new Receipt(Status.CAPTURED, message.logicalId().toString());
    }
}

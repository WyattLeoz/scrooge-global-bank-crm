package com.scrooge.crm.clientmanagement.infrastructure.eventbridge;

import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutbox;
import com.scrooge.crm.clientmanagement.infrastructure.config.BusinessEventProperties;
import com.scrooge.crm.clientmanagement.domain.shared.SanitizedJson;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequest;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequestEntry;

@Component
public class EventBridgeBusinessEventAdapter implements BusinessEventDeliveryPort {
    private final EventBridgeClient client;
    private final BusinessEventProperties properties;
    private final SanitizedJson json;

    public EventBridgeBusinessEventAdapter(EventBridgeClient client, BusinessEventProperties properties,
        SanitizedJson json) {
        this.client = client;
        this.properties = properties;
        this.json = json;
    }

    @Override
    public void deliver(BusinessEventOutbox event) {
        String detail = json.write(new EventEnvelope(event.eventId(), event.deduplicationKey(),
            json.read(event.payload())));
        var response = client.putEvents(PutEventsRequest.builder().entries(PutEventsRequestEntry.builder()
            .eventBusName(properties.busName()).source(properties.source()).detailType(event.eventType())
            .time(event.createdAt()).detail(detail).build()).build());
        if (response.failedEntryCount() != null && response.failedEntryCount() > 0) {
            throw new IllegalStateException("EventBridge rejected business event");
        }
    }

    private record EventEnvelope(java.util.UUID eventId, String deduplicationKey, Object data) { }
}

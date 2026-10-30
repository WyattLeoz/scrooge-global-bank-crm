package com.scrooge.crm.engagementoutreach.infrastructure.eventbridge;

import com.scrooge.crm.engagementoutreach.domain.event.DeliveryResult;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEvent;
import com.scrooge.crm.engagementoutreach.domain.event.EventSubscriberPort;
import com.scrooge.crm.engagementoutreach.domain.event.EventType;
import java.util.LinkedHashMap;
import java.util.Map;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequest;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequestEntry;
import tools.jackson.databind.json.JsonMapper;

/** Sends only event metadata; the existing event-delivery journal owns retries. */
public final class EventBridgeAuditSubscriber implements EventSubscriberPort {
    private final EventBridgeClient client;
    private final String bus;
    private final String entity;
    private final JsonMapper json = JsonMapper.builder().build();

    public EventBridgeAuditSubscriber(EventBridgeClient client, String bus, String entity) {
        this.client = client;
        this.bus = bus;
        this.entity = entity;
    }

    public String name() { return "SHARED_AUDIT"; }

    public boolean accepts(EventType type) { return true; }

    public DeliveryResult deliver(DomainEvent event) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("schemaVersion", 1);
        detail.put("eventId", event.getEventId().toString());
        detail.put("idempotencyKey", event.getEventId().toString());
        detail.put("legalEntityId", entity);
        detail.put("correlationId", event.getCorrelationId());
        detail.put("actorId", event.getActorId());
        if (event.getClientId() != null) detail.put("clientId", event.getClientId().toString());
        detail.put("action", action(event));
        detail.put("outcome", "SUCCEEDED");
        detail.put("occurredAt", event.getOccurredAt().toString());
        try {
            var response = client.putEvents(PutEventsRequest.builder().entries(PutEventsRequestEntry.builder()
                    .eventBusName(bus).source("crm.engagement-outreach").detailType("CRM Audit Event")
                    .detail(json.writeValueAsString(detail)).build()).build());
            return response.failedEntryCount() != null && response.failedEntryCount() == 0
                    ? DeliveryResult.DELIVERED : DeliveryResult.RETRY;
        } catch (RuntimeException failure) {
            return DeliveryResult.RETRY;
        }
    }

    private static String action(DomainEvent event) {
        return switch (EventType.valueOf(event.getEventType())) {
            case ATTEMPT_LOGGED -> "OUTREACH_ATTEMPT_LOGGED";
            case CONTACT_RULE_OVERRIDDEN -> "CONTACT_RULE_OVERRIDDEN";
            case ENGAGEMENT_STATE_CHANGED -> "ENGAGEMENT_STATE_CHANGED";
            case CLIENT_OUTREACH_CLOSED -> "CLIENT_OUTREACH_CLOSED";
            case CLIENT_OUTREACH_REOPENED -> "CLIENT_OUTREACH_REOPENED";
            case WORKFLOW_CHANGED -> "OUTREACH_WORKFLOW_CHANGED";
            case WORKFLOW_RUN_CHANGED -> "OUTREACH_WORKFLOW_RUN_CHANGED";
            case CAMPAIGN_CHANGED -> switch (event.getPayload().path("change").asString("")) {
                case "CREATED" -> "CAMPAIGN_CREATED";
                case "STATUS_CHANGED" -> "CAMPAIGN_STATUS_CHANGED";
                default -> "CAMPAIGN_UPDATED";
            };
        };
    }
}

package com.scrooge.crm.engagementoutreach.infrastructure.eventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.scrooge.crm.engagementoutreach.domain.event.DeliveryResult;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEvent;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequest;
import software.amazon.awssdk.services.eventbridge.model.PutEventsResponse;
import tools.jackson.databind.json.JsonMapper;

class EventBridgeAuditSubscriberTest {
    private final EventBridgeClient client = mock(EventBridgeClient.class);
    private final EventBridgeAuditSubscriber subscriber = new EventBridgeAuditSubscriber(client, "crm-events", "sg");

    private DomainEvent event() {
        return new DomainEvent(UUID.randomUUID(), "CLIENT_OUTREACH_CLOSED", 1, UUID.randomUUID(), "actor", "correlation",
                Instant.now(), JsonMapper.builder().build().readTree("{\"reason\":\"DO_NOT_CONTACT\",\"private\":\"must stay local\"}"));
    }

    @Test
    void publishesActionWithoutDomainPayload() {
        when(client.putEvents(any(PutEventsRequest.class))).thenReturn(PutEventsResponse.builder().failedEntryCount(0).build());
        assertThat(subscriber.deliver(event())).isEqualTo(DeliveryResult.DELIVERED);
        var request = ArgumentCaptor.forClass(PutEventsRequest.class);
        verify(client).putEvents(request.capture());
        var entry = request.getValue().entries().getFirst();
        assertThat(entry.source()).isEqualTo("crm.engagement-outreach");
        assertThat(entry.detail()).contains("CLIENT_OUTREACH_CLOSED").doesNotContain("must stay local", "encryptedPayload");
    }

    @Test
    void failedEntryIsRetried() {
        when(client.putEvents(any(PutEventsRequest.class))).thenReturn(PutEventsResponse.builder().failedEntryCount(1).build());
        assertThat(subscriber.deliver(event())).isEqualTo(DeliveryResult.RETRY);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "WORKFLOW_CHANGED,OUTREACH_WORKFLOW_CHANGED",
        "WORKFLOW_RUN_CHANGED,OUTREACH_WORKFLOW_RUN_CHANGED"
    })
    void workflowEventsAnEarlierReleaseLeftStillPublishWithoutMessageContent(String type, String action) {
        when(client.putEvents(any(PutEventsRequest.class))).thenReturn(PutEventsResponse.builder().failedEntryCount(0).build());
        UUID clientId = type.equals("WORKFLOW_RUN_CHANGED") ? UUID.randomUUID() : null;
        var event = new DomainEvent(UUID.randomUUID(), type, 1, clientId, "actor", "correlation",
                Instant.now(), JsonMapper.builder().build().readTree("{\"body\":\"private workflow email\"}"));
        assertThat(subscriber.deliver(event)).isEqualTo(DeliveryResult.DELIVERED);
        var request = ArgumentCaptor.forClass(PutEventsRequest.class);
        verify(client).putEvents(request.capture());
        var detail = JsonMapper.builder().build().readTree(request.getValue().entries().getFirst().detail());
        assertThat(detail.path("action").asString()).isEqualTo(action);
        assertThat(detail.has("clientId")).isEqualTo(clientId != null);
        assertThat(detail.toString()).doesNotContain("private workflow email");
    }
}

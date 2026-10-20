package com.scrooge.crm.clientmanagement.infrastructure.eventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutbox;
import com.scrooge.crm.clientmanagement.infrastructure.serialization.JacksonSanitizedJson;
import com.scrooge.crm.clientmanagement.infrastructure.config.BusinessEventProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequest;
import software.amazon.awssdk.services.eventbridge.model.PutEventsResponse;

class EventBridgeBusinessEventAdapterTest {
    @Test
    void publishesStableEventAndDeduplicationIdentityWithMetadataPayload() {
        EventBridgeClient client = mock(EventBridgeClient.class);
        when(client.putEvents(any(PutEventsRequest.class)))
            .thenReturn(PutEventsResponse.builder().failedEntryCount(0).build());
        var properties = new BusinessEventProperties("crm-events", "crm.client-management",
            "ap-southeast-1", null, 3, Duration.ofSeconds(1), 10);
        var event = new BusinessEventOutbox("TransactionsImported", "ImportRun", UUID.randomUUID(),
            "SG", "{\"acceptedCount\":1}", "transactions-imported:run:0",
            Instant.parse("2026-10-11T00:00:00Z"));

        new EventBridgeBusinessEventAdapter(client, properties,
            new JacksonSanitizedJson(new ObjectMapper())).deliver(event);

        var request = ArgumentCaptor.forClass(PutEventsRequest.class);
        verify(client).putEvents(request.capture());
        var entry = request.getValue().entries().getFirst();
        assertThat(entry.eventBusName()).isEqualTo("crm-events");
        assertThat(entry.source()).isEqualTo("crm.client-management");
        assertThat(entry.detailType()).isEqualTo("TransactionsImported");
        assertThat(entry.detail()).contains(event.eventId().toString(),
            "transactions-imported:run:0", "\"acceptedCount\":1");
    }
}

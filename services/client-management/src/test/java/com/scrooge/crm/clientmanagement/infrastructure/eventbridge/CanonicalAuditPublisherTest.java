package com.scrooge.crm.clientmanagement.infrastructure.eventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.infrastructure.config.BusinessEventProperties;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequest;
import software.amazon.awssdk.services.eventbridge.model.PutEventsResponse;
import tools.jackson.databind.json.JsonMapper;

class CanonicalAuditPublisherTest {
    private final EventBridgeClient client = mock(EventBridgeClient.class);
    private final CanonicalAuditPublisher publisher = new CanonicalAuditPublisher(client,
            new BusinessEventProperties("crm-events", "crm.client-management", "ap-southeast-1", null, 3, null, 25));

    @Test
    void publishesOnlyCanonicalMetadata() {
        when(client.putEvents(any(PutEventsRequest.class))).thenReturn(PutEventsResponse.builder().failedEntryCount(0).build());
        UUID event = UUID.randomUUID();
        publisher.publish(event, "key", "sg", "correlation", "actor", UUID.randomUUID(), null, null,
                "CLIENT_READ", "SUCCEEDED", null, Instant.parse("2026-10-27T00:00:00Z"));
        var request = ArgumentCaptor.forClass(PutEventsRequest.class);
        verify(client).putEvents(request.capture());
        var entry = request.getValue().entries().getFirst();
        assertThat(entry.source()).isEqualTo("crm.client-management");
        assertThat(entry.detailType()).isEqualTo("CRM Audit Event");
        var detail = JsonMapper.builder().build().readTree(entry.detail());
        assertThat(detail.path("eventId").asString()).isEqualTo(event.toString());
        assertThat(detail.has("encryptedPayload")).isFalse();
        assertThat(detail.has("sanitizedPayload")).isFalse();
    }

    @Test
    void failedEntryRemainsRetryableByTheOutbox() {
        when(client.putEvents(any(PutEventsRequest.class))).thenReturn(PutEventsResponse.builder().failedEntryCount(1).build());
        assertThatThrownBy(() -> publisher.publish(UUID.randomUUID(), "key", "sg", "correlation", "actor",
                null, null, null, "CLIENT_READ", "FAILED", null, Instant.now()))
                .isInstanceOf(AuditStoreException.class);
    }
}

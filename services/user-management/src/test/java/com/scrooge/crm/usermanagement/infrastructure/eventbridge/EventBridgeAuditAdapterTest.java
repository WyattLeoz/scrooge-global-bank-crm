package com.scrooge.crm.usermanagement.infrastructure.eventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.scrooge.crm.usermanagement.domain.audit.*;
import com.scrooge.crm.usermanagement.infrastructure.config.AuditEventBusProperties;
import com.scrooge.crm.usermanagement.infrastructure.config.SharedAuditOwnerProperties;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequest;
import software.amazon.awssdk.services.eventbridge.model.PutEventsResponse;
import tools.jackson.databind.json.JsonMapper;

class EventBridgeAuditAdapterTest {
    private final EventBridgeClient client = mock(EventBridgeClient.class);
    private final EventBridgeAuditAdapter adapter = new EventBridgeAuditAdapter(client,
            new AuditEventBusProperties("crm-events", "ap-southeast-1"),
            new SharedAuditOwnerProperties("sg", 262144));

    private CanonicalAuditEvent event() {
        return CanonicalAuditEvent.create(UUID.fromString("1392d6a0-bd52-48b3-a3c7-d29cf5d87a0c"),
                "key", AuditSourceService.CLIENT_MANAGEMENT, "sg", "corr", "actor", null,
                UUID.fromString("4cb8d49c-6e09-4c51-9b40-b91991554dc1"), null,
                "CLIENT_READ", AuditOutcome.SUCCEEDED, null,
                Instant.parse("2026-10-27T07:44:19.089123456Z"), CanonicalAuditPayload.none());
    }

    @Test
    void publishesSafeMetadataAndDigest() {
        when(client.putEvents(any(PutEventsRequest.class))).thenReturn(PutEventsResponse.builder().failedEntryCount(0).build());
        assertThat(adapter.deliver(event())).isEqualTo(AuditDeliveryOutcome.ACCEPTED);
        var request = ArgumentCaptor.forClass(PutEventsRequest.class);
        verify(client).putEvents(request.capture());
        var entry = request.getValue().entries().getFirst();
        var detail = JsonMapper.builder().build().readTree(entry.detail());
        assertThat(entry.source()).isEqualTo("crm.client-management");
        assertThat(detail.has("sourceService")).isFalse();
        assertThat(detail.has("payload")).isFalse();
        assertThat(detail.path("occurredAt").asString()).isEqualTo("2026-10-27T07:44:19.089123456Z");
        assertThat(detail.path("contentDigest").asString()).hasSize(64);
    }

    @Test
    void rejectedEntryKeepsTheProducerOutboxRetryable() {
        when(client.putEvents(any(PutEventsRequest.class))).thenReturn(PutEventsResponse.builder().failedEntryCount(1).build());
        assertThat(adapter.deliver(event())).isEqualTo(AuditDeliveryOutcome.UNAVAILABLE);
    }
}

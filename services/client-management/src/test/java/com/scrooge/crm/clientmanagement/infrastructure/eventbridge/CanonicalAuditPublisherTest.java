package com.scrooge.crm.clientmanagement.infrastructure.eventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.infrastructure.config.BusinessEventProperties;
import java.time.Instant;
import java.util.Map;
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
    void reminderChangesArePublishedAsClientReminderActions() {
        when(client.putEvents(any(PutEventsRequest.class))).thenReturn(PutEventsResponse.builder().failedEntryCount(0).build());
        Map<AuditAction, String> expected = Map.of(
                AuditAction.REMINDER_COMPLETED, "CLIENT_REMINDER_COMPLETED",
                AuditAction.REMINDER_SNOOZED, "CLIENT_REMINDER_SNOOZED",
                AuditAction.REMINDER_REOPENED, "CLIENT_REMINDER_REOPENED");
        var store = publisher.eventBridgeClientAudit();
        expected.forEach((action, canonical) -> {
            clearInvocations(client);
            store.store(new AuditEvent(UUID.randomUUID(), "key", "correlation", "sg", "agent", UUID.randomUUID(), action,
                    AuditOutcome.SUCCESS, Instant.parse("2026-11-03T00:00:00Z"), new EncryptedPayload("k1", new byte[] {1})));
            var request = ArgumentCaptor.forClass(PutEventsRequest.class);
            verify(client).putEvents(request.capture());
            var detail = JsonMapper.builder().build().readTree(request.getValue().entries().getFirst().detail());
            assertThat(detail.path("action").asString()).isEqualTo(canonical);
            assertThat(detail.path("outcome").asString()).isEqualTo("SUCCEEDED");
        });
    }

    @Test
    void aSkippedDuplicateFileIsPublishedAsSucceededWithItsReason() {
        when(client.putEvents(any(PutEventsRequest.class))).thenReturn(PutEventsResponse.builder().failedEntryCount(0).build());
        UUID run = UUID.randomUUID();
        publisher.eventBridgeImportAudit().deliver(new ImportAuditOutbox(UUID.randomUUID(),
                "import-run:" + run + ":completed", "import:" + run, "SYSTEM", run,
                ImportAuditAction.TRANSACTION_IMPORT_COMPLETED, ImportAuditOutcome.SKIPPED, "DUPLICATE_FILE",
                Instant.parse("2026-11-02T09:20:00Z"), "{\"processedCount\":0}"), "sg");
        var request = ArgumentCaptor.forClass(PutEventsRequest.class);
        verify(client).putEvents(request.capture());
        var detail = JsonMapper.builder().build().readTree(request.getValue().entries().getFirst().detail());
        // The shared audit vocabulary has no SKIPPED.
        assertThat(detail.path("outcome").asString()).isEqualTo("SUCCEEDED");
        assertThat(detail.path("reasonCode").asString()).isEqualTo("DUPLICATE_FILE");
        assertThat(detail.path("action").asString()).isEqualTo("TRANSACTION_IMPORT_COMPLETED");
        assertThat(detail.has("sanitizedPayload")).isFalse();
    }

    @Test
    void aPartlyKeptRunIsPublishedAsPartiallySuccessfulWithItsOwnReason() {
        when(client.putEvents(any(PutEventsRequest.class))).thenReturn(PutEventsResponse.builder().failedEntryCount(0).build());
        UUID run = UUID.randomUUID();
        publisher.eventBridgeImportAudit().deliver(new ImportAuditOutbox(UUID.randomUUID(),
                "import-run:" + run + ":completed", "import:" + run, "SYSTEM", run,
                ImportAuditAction.TRANSACTION_IMPORT_COMPLETED, ImportAuditOutcome.PARTIALLY_SUCCESSFUL, null,
                Instant.parse("2026-11-02T09:20:00Z"), "{\"processedCount\":9}"), "sg");
        var request = ArgumentCaptor.forClass(PutEventsRequest.class);
        verify(client).putEvents(request.capture());
        var detail = JsonMapper.builder().build().readTree(request.getValue().entries().getFirst().detail());
        assertThat(detail.path("outcome").asString()).isEqualTo("PARTIALLY_SUCCESSFUL");
        assertThat(detail.has("reasonCode")).isFalse();
    }

    @Test
    void failedEntryRemainsRetryableByTheOutbox() {
        when(client.putEvents(any(PutEventsRequest.class))).thenReturn(PutEventsResponse.builder().failedEntryCount(1).build());
        assertThatThrownBy(() -> publisher.publish(UUID.randomUUID(), "key", "sg", "correlation", "actor",
                null, null, null, "CLIENT_READ", "FAILED", null, Instant.now()))
                .isInstanceOf(AuditStoreException.class);
    }
}

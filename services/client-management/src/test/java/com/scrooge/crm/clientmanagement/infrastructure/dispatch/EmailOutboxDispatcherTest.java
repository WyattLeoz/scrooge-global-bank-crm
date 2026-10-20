package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.notification.EmailDeliveryException;
import com.scrooge.crm.clientmanagement.domain.notification.EmailDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import com.scrooge.crm.clientmanagement.infrastructure.config.SesProperties;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.EmailOutboxDispatcher.OutboxEmailRow;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.EmailOutboxDispatcher.RecipientRow;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class EmailOutboxDispatcherTest {

    private static final Instant NOW = Instant.parse("2026-09-18T10:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final EmailDeliveryPort emailDelivery = mock(EmailDeliveryPort.class);
    private final PayloadEncryptionPort encryption = mock(PayloadEncryptionPort.class);
    private final SesProperties properties = new SesProperties(
        "ap-southeast-1",
        null,
        "no-reply@scrooge.example",
        3,
        1000,
        50
    );
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    private EmailOutboxDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        dispatcher = new EmailOutboxDispatcher(jdbc, emailDelivery, encryption, properties, clock, meterRegistry);
    }

    @Test
    void dispatchPendingEmails_successfulDelivery_decryptsAndUpdatesToDelivered() {
        UUID eventId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        OutboxEmailRow emailRow = new OutboxEmailRow(
            eventId, 0, "dedup-email-1", "corr-email-1", "SG-TEST-ENTITY",
            "agent-1", clientId, EmailEventType.CLIENT_CREATED, NOW
        );
        RecipientRow recipientRow = new RecipientRow(
            UUID.randomUUID(), "fingerprint-1", "key-1", "cipher-1".getBytes(StandardCharsets.UTF_8)
        );

        when(jdbc.query(contains("FROM email_outbox"), any(RowMapper.class), any(Timestamp.class), anyInt()))
            .thenReturn(List.of(emailRow));
        when(jdbc.query(contains("FROM email_recipient"), any(RowMapper.class), eq(eventId)))
            .thenReturn(List.of(recipientRow));
        when(encryption.decrypt(any(EncryptedPayload.class)))
            .thenReturn("client@example.com");

        int processed = dispatcher.dispatchPendingEmails();

        assertThat(processed).isEqualTo(1);
        verify(emailDelivery).sendNotification(
            eq("client@example.com"),
            eq(EmailEventType.CLIENT_CREATED),
            eq(eventId),
            eq("corr-email-1")
        );
        verify(jdbc).update(
            contains("SET delivery_state = 'DELIVERED'"),
            eq(Timestamp.from(NOW)),
            eq(Timestamp.from(NOW)),
            eq(eventId)
        );
        assertThat(meterRegistry.counter("crm.email.dispatch.success").count()).isEqualTo(1.0);
    }

    @Test
    void dispatchPendingEmails_deduplicatesEquivalentRecipientAddresses() {
        UUID eventId = UUID.randomUUID();
        OutboxEmailRow emailRow = new OutboxEmailRow(
            eventId, 0, "dedup-email-2", "corr-email-2", "SG-TEST-ENTITY",
            "agent-1", UUID.randomUUID(), EmailEventType.PROFILE_UPDATED, NOW
        );
        RecipientRow recipient1 = new RecipientRow(
            UUID.randomUUID(), "fp1", "key-1", "cipher-1".getBytes(StandardCharsets.UTF_8)
        );
        RecipientRow recipient2 = new RecipientRow(
            UUID.randomUUID(), "fp2", "key-1", "cipher-2".getBytes(StandardCharsets.UTF_8)
        );

        when(jdbc.query(contains("FROM email_outbox"), any(RowMapper.class), any(Timestamp.class), anyInt()))
            .thenReturn(List.of(emailRow));
        when(jdbc.query(contains("FROM email_recipient"), any(RowMapper.class), eq(eventId)))
            .thenReturn(List.of(recipient1, recipient2));
        // Equivalent addresses with casing and whitespace differences
        when(encryption.decrypt(any(EncryptedPayload.class)))
            .thenReturn("Jane.Tan@Example.COM ", "  jane.tan@example.com");

        int processed = dispatcher.dispatchPendingEmails();

        assertThat(processed).isEqualTo(1);
        // Only sent once because the normalized address is identical
        verify(emailDelivery, times(1)).sendNotification(
            eq("jane.tan@example.com"),
            eq(EmailEventType.PROFILE_UPDATED),
            eq(eventId),
            eq("corr-email-2")
        );
    }

    @Test
    void dispatchPendingEmails_transientFailure_incrementsAttemptsAndCalculatesExponentialBackoff() {
        UUID eventId = UUID.randomUUID();
        OutboxEmailRow emailRow = new OutboxEmailRow(
            eventId, 0, "dedup-email-3", "corr-email-3", "SG-TEST-ENTITY",
            "agent-1", UUID.randomUUID(), EmailEventType.VERIFICATION_CHANGED, NOW
        );
        RecipientRow recipientRow = new RecipientRow(
            UUID.randomUUID(), "fp1", "key-1", "cipher-1".getBytes(StandardCharsets.UTF_8)
        );

        when(jdbc.query(contains("FROM email_outbox"), any(RowMapper.class), any(Timestamp.class), anyInt()))
            .thenReturn(List.of(emailRow));
        when(jdbc.query(contains("FROM email_recipient"), any(RowMapper.class), eq(eventId)))
            .thenReturn(List.of(recipientRow));
        when(encryption.decrypt(any(EncryptedPayload.class)))
            .thenReturn("client@example.com");
        doThrow(new EmailDeliveryException("SES network timeout"))
            .when(emailDelivery).sendNotification(anyString(), any(), any(), any());

        int processed = dispatcher.dispatchPendingEmails();

        assertThat(processed).isEqualTo(1);
        Instant expectedAvailable = NOW.plusMillis(1000);
        verify(jdbc).update(
            contains("SET delivery_state = 'PENDING'"),
            eq(Timestamp.from(expectedAvailable)),
            eq(Timestamp.from(NOW)),
            eq(1),
            eq(eventId)
        );
        assertThat(meterRegistry.counter("crm.email.dispatch.failure").count()).isEqualTo(1.0);
    }

    @Test
    void dispatchPendingEmails_permanentFailure_transitionsToFailedState() {
        UUID eventId = UUID.randomUUID();
        // Attempt count 2 -> next is 3 which reaches maxDeliveryAttempts (3)
        OutboxEmailRow emailRow = new OutboxEmailRow(
            eventId, 2, "dedup-email-4", "corr-email-4", "SG-TEST-ENTITY",
            "agent-1", UUID.randomUUID(), EmailEventType.CLIENT_DELETED, NOW
        );
        RecipientRow recipientRow = new RecipientRow(
            UUID.randomUUID(), "fp1", "key-1", "cipher-1".getBytes(StandardCharsets.UTF_8)
        );

        when(jdbc.query(contains("FROM email_outbox"), any(RowMapper.class), any(Timestamp.class), anyInt()))
            .thenReturn(List.of(emailRow));
        when(jdbc.query(contains("FROM email_recipient"), any(RowMapper.class), eq(eventId)))
            .thenReturn(List.of(recipientRow));
        when(encryption.decrypt(any(EncryptedPayload.class)))
            .thenReturn("client@example.com");
        doThrow(new EmailDeliveryException("Permanent bounce"))
            .when(emailDelivery).sendNotification(anyString(), any(), any(), any());

        int processed = dispatcher.dispatchPendingEmails();

        assertThat(processed).isEqualTo(1);
        verify(jdbc).update(
            contains("SET delivery_state = 'FAILED'"),
            eq(Timestamp.from(NOW)),
            eq(3),
            eq(eventId)
        );
        assertThat(meterRegistry.counter("crm.email.dispatch.failed_permanent").count()).isEqualTo(1.0);
    }

    @Test
    void redriveFailedEmails_updatesFailedRowsToPending() {
        when(jdbc.update(contains("UPDATE email_outbox"), any(Timestamp.class)))
            .thenReturn(4);

        int count = dispatcher.redriveFailedEmails();

        assertThat(count).isEqualTo(4);
        assertThat(meterRegistry.counter("crm.email.dispatch.redrive").count()).isEqualTo(4.0);
    }

    @Test
    void redriveEmail_specificEvent_returnsTrueWhenUpdated() {
        UUID eventId = UUID.randomUUID();
        when(jdbc.update(contains("UPDATE email_outbox"), any(Timestamp.class), eq(eventId)))
            .thenReturn(1);

        boolean updated = dispatcher.redriveEmail(eventId);

        assertThat(updated).isTrue();
        assertThat(meterRegistry.counter("crm.email.dispatch.redrive").count()).isEqualTo(1.0);
    }
}

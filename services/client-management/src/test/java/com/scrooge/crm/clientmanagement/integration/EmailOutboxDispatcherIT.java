package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.notification.EmailDeliveryException;
import com.scrooge.crm.clientmanagement.domain.notification.EmailDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEvent;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.notification.EmailRecipient;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.notification.NotificationOutboxPort;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.EmailOutboxDispatcher;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class EmailOutboxDispatcherIT {

    private static final Instant NOW = Instant.parse("2026-09-18T10:00:00Z");
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final String AGENT_ID = "agent-123";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NotificationOutboxPort notificationOutboxPort;

    @Autowired
    private ClientRepository clientRepository;

    @Autowired
    private PayloadEncryptionPort encryption;

    @Autowired
    private EmailOutboxDispatcher dispatcher;

    @MockitoBean
    private EmailDeliveryPort emailDelivery;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE email_event, client CASCADE");
    }

    @Test
    void successfulDispatch_decryptsAndDelivers_marksDelivered() {
        UUID eventId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        String plainEmail = "client@example.com";

        EncryptedPayload encryptedEmail = encryption.encrypt(plainEmail);
        EmailRecipient recipient = new EmailRecipient(
            UUID.randomUUID(),
            sha256(plainEmail),
            encryptedEmail
        );

        EmailEvent event = new EmailEvent(
            eventId,
            "dedup-" + eventId,
            "corr-" + eventId,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            clientId,
            EmailEventType.CLIENT_CREATED,
            NOW,
            List.of(recipient)
        );
        notificationOutboxPort.append(event);

        assertThat(count("email_outbox WHERE delivery_state = 'PENDING'")).isEqualTo(1);

        int dispatched = dispatcher.dispatchPendingEmails();
        assertThat(dispatched).isEqualTo(1);

        verify(emailDelivery).sendNotification(
            eq(plainEmail),
            eq(EmailEventType.CLIENT_CREATED),
            eq(eventId),
            eq("corr-" + eventId)
        );

        assertThat(count("email_outbox WHERE delivery_state = 'DELIVERED'")).isEqualTo(1);
        assertThat(count("email_outbox WHERE delivery_state = 'PENDING'")).isZero();

        Integer attempts = jdbc.queryForObject(
            "SELECT attempt_count FROM email_outbox WHERE event_id = ?",
            Integer.class,
            eventId
        );
        assertThat(attempts).isEqualTo(1);

        Timestamp deliveredAt = jdbc.queryForObject(
            "SELECT delivered_at FROM email_outbox WHERE event_id = ?",
            Timestamp.class,
            eventId
        );
        assertThat(deliveredAt).isNotNull();

        // Subsequent poll skips delivered events
        int reprocessed = dispatcher.dispatchPendingEmails();
        assertThat(reprocessed).isZero();
    }

    @Test
    void recipientDeduplication_equivalentAddressesDispatchedOnce() {
        UUID eventId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();

        // Two variants of the same email address that differ in casing and whitespace
        String emailVariant1 = "Jane.Tan@Example.COM ";
        String emailVariant2 = "  jane.tan@example.com";

        EncryptedPayload enc1 = encryption.encrypt(emailVariant1);
        EncryptedPayload enc2 = encryption.encrypt(emailVariant2);

        EmailRecipient recipient1 = new EmailRecipient(
            UUID.randomUUID(),
            sha256(emailVariant1),
            enc1
        );
        EmailRecipient recipient2 = new EmailRecipient(
            UUID.randomUUID(),
            sha256(emailVariant2),
            enc2
        );

        EmailEvent event = new EmailEvent(
            eventId,
            "dedup-" + eventId,
            "corr-" + eventId,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            clientId,
            EmailEventType.PROFILE_UPDATED,
            NOW,
            List.of(recipient1, recipient2)
        );
        notificationOutboxPort.append(event);

        int dispatched = dispatcher.dispatchPendingEmails();
        assertThat(dispatched).isEqualTo(1);

        // Dispatched only once to the normalized lowercase address
        verify(emailDelivery, times(1)).sendNotification(
            eq("jane.tan@example.com"),
            eq(EmailEventType.PROFILE_UPDATED),
            eq(eventId),
            eq("corr-" + eventId)
        );
        assertThat(count("email_outbox WHERE delivery_state = 'DELIVERED'")).isEqualTo(1);
    }

    @Test
    void profileUpdate_dualRecipients_dispatchesToBothOldAndNew() {
        UUID eventId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();

        String oldEmail = "old.email@example.com";
        String newEmail = "new.email@example.com";

        EmailRecipient recipientOld = new EmailRecipient(
            UUID.randomUUID(),
            sha256(oldEmail),
            encryption.encrypt(oldEmail)
        );
        EmailRecipient recipientNew = new EmailRecipient(
            UUID.randomUUID(),
            sha256(newEmail),
            encryption.encrypt(newEmail)
        );

        EmailEvent event = new EmailEvent(
            eventId,
            "dedup-" + eventId,
            "corr-" + eventId,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            clientId,
            EmailEventType.PROFILE_UPDATED,
            NOW,
            List.of(recipientOld, recipientNew)
        );
        notificationOutboxPort.append(event);

        int dispatched = dispatcher.dispatchPendingEmails();
        assertThat(dispatched).isEqualTo(1);

        verify(emailDelivery).sendNotification(
            eq(oldEmail),
            eq(EmailEventType.PROFILE_UPDATED),
            eq(eventId),
            eq("corr-" + eventId)
        );
        verify(emailDelivery).sendNotification(
            eq(newEmail),
            eq(EmailEventType.PROFILE_UPDATED),
            eq(eventId),
            eq("corr-" + eventId)
        );
        assertThat(count("email_outbox WHERE delivery_state = 'DELIVERED'")).isEqualTo(1);
    }

    @Test
    void transientFailure_incrementsAttemptsAndSetsBackoff() {
        UUID eventId = UUID.randomUUID();
        EmailEvent event = sampleEvent(eventId);
        notificationOutboxPort.append(event);

        doThrow(new EmailDeliveryException("SES connection timeout"))
            .when(emailDelivery).sendNotification(any(), any(), any(), any());

        int dispatched = dispatcher.dispatchPendingEmails();
        assertThat(dispatched).isEqualTo(1);

        assertThat(count("email_outbox WHERE delivery_state = 'PENDING'")).isEqualTo(1);
        assertThat(count("email_outbox WHERE attempt_count = 1")).isEqualTo(1);

        Timestamp availableAt = jdbc.queryForObject(
            "SELECT available_at FROM email_outbox WHERE event_id = ?",
            Timestamp.class,
            eventId
        );
        assertThat(availableAt).isNotNull();
        assertThat(availableAt.toInstant()).isAfter(NOW);
    }

    @Test
    void permanentFailureAfter3Attempts_marksFailed() {
        UUID eventId = UUID.randomUUID();
        EmailEvent event = sampleEvent(eventId);
        notificationOutboxPort.append(event);

        // Pre-set attempt_count = 2 (next attempt will be 3 = maxDeliveryAttempts)
        jdbc.update("UPDATE email_outbox SET attempt_count = 2 WHERE event_id = ?", eventId);

        doThrow(new EmailDeliveryException("Permanent bounce from SES"))
            .when(emailDelivery).sendNotification(any(), any(), any(), any());

        int dispatched = dispatcher.dispatchPendingEmails();
        assertThat(dispatched).isEqualTo(1);

        assertThat(count("email_outbox WHERE delivery_state = 'FAILED'")).isEqualTo(1);
        assertThat(count("email_outbox WHERE attempt_count = 3")).isEqualTo(1);
    }

    @Test
    void redrive_resetsFailedToPendingAndAllowsSubsequentSuccessfulDispatch() {
        UUID eventId = UUID.randomUUID();
        EmailEvent event = sampleEvent(eventId);
        notificationOutboxPort.append(event);

        jdbc.update("UPDATE email_outbox SET delivery_state = 'FAILED', attempt_count = 3 WHERE event_id = ?", eventId);
        assertThat(count("email_outbox WHERE delivery_state = 'FAILED'")).isEqualTo(1);

        int redriven = dispatcher.redriveFailedEmails();
        assertThat(redriven).isEqualTo(1);

        assertThat(count("email_outbox WHERE delivery_state = 'PENDING'")).isEqualTo(1);
        assertThat(count("email_outbox WHERE attempt_count = 0")).isEqualTo(1);

        // Now dispatch succeeds
        int dispatched = dispatcher.dispatchPendingEmails();
        assertThat(dispatched).isEqualTo(1);
        assertThat(count("email_outbox WHERE delivery_state = 'DELIVERED'")).isEqualTo(1);
    }

    @Test
    void externalFailureDoesNotRollbackCommittedBusinessData() {
        // Business operation persists client and queues email outbox record
        ClientId clientId = ClientId.generate();
        ClientProfile profile = new ClientProfile(
            new PersonName("Tan"),
            new PersonName("Ah Kow"),
            LocalDate.of(1990, 1, 1),
            Gender.MALE,
            new EmailAddress("tan@example.com"),
            new PhoneNumber("+6581234567"),
            new PostalAddress("10 Orchard Rd", "Singapore", "Singapore", "Singapore", "238888")
        );
        Client client = Client.create(clientId, LEGAL_ENTITY_ID, AGENT_ID, profile, NOW);
        clientRepository.saveAndFlush(client);

        EmailEvent event = sampleEvent(UUID.randomUUID());
        notificationOutboxPort.append(event);

        // External SES delivery fails
        doThrow(new EmailDeliveryException("SES service outage"))
            .when(emailDelivery).sendNotification(any(), any(), any(), any());

        dispatcher.dispatchPendingEmails();

        // Business data is untouched and safely retained (LCC11, LCC14)
        assertThat(clientRepository.findByClientId(clientId.value())).isPresent();
    }

    private EmailEvent sampleEvent(UUID eventId) {
        String email = "client." + eventId + "@example.com";
        EmailRecipient recipient = new EmailRecipient(
            UUID.randomUUID(),
            sha256(email),
            encryption.encrypt(email)
        );
        return new EmailEvent(
            eventId,
            "dedup-" + eventId,
            "corr-" + eventId,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            UUID.randomUUID(),
            EmailEventType.CLIENT_CREATED,
            NOW,
            List.of(recipient)
        );
    }

    private static String sha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private int count(String tableAndWhere) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM " + tableAndWhere, Integer.class);
        return count == null ? 0 : count;
    }
}

package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.infrastructure.usermanagement.UserManagementAuditAdapter;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.ClientReservationService;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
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
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AuditOutboxDispatcher;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.EmailOutboxDispatcher;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Rehearsal test suite exercising concrete operational recovery runbook procedures (T28)
 * in a local containerized environment against PostgreSQL 18.6:
 * 1. Audit outbox dead-letter recovery and redrive.
 * 2. Email outbox dead-letter recovery and redrive.
 * 3. Expired lifecycle reservation reconciliation.
 * 4. Readiness health probe evaluation for ALB routing.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class OperationalRunbookRehearsalIT {

    private static final Instant NOW = Instant.parse("2026-09-19T10:00:00Z");
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final String AGENT_ID = "agent-ops-01";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AuditOutboxPort auditOutboxPort;

    @Autowired
    private NotificationOutboxPort notificationOutboxPort;

    @Autowired
    private PayloadEncryptionPort encryption;

    @Autowired
    private AuditOutboxDispatcher auditDispatcher;

    @Autowired
    private EmailOutboxDispatcher emailDispatcher;

    @Autowired
    private ClientReservationService reservationService;

    @Autowired
    private ClientRepository clientRepository;

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private UserManagementAuditAdapter auditStore;

    @MockitoBean
    private EmailDeliveryPort emailDelivery;

    @BeforeEach
    void cleanState() {
        jdbc.execute("TRUNCATE TABLE client_lifecycle_reservation, email_event, audit_event, "
            + "authorization_audit_event, client CASCADE");
    }

    @Test
    void runbookProcedure_rehearseAuditOutboxDeadLetterRedrive() {
        UUID eventId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        AuditEvent event = new AuditEvent(
            eventId,
            "dedup-" + eventId,
            "corr-" + eventId,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            clientId,
            AuditAction.UPDATE,
            AuditOutcome.SUCCESS,
            NOW,
            new EncryptedPayload("key-ops", "ciphertext".getBytes(StandardCharsets.UTF_8))
        );
        auditOutboxPort.append(event);

        // Simulate 3 exhausted attempts transitioning to dead-letter FAILED state
        jdbc.update(
            "UPDATE audit_outbox SET delivery_state = 'FAILED', attempt_count = 3 WHERE event_id = ?",
            eventId
        );

        Integer failedCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_outbox WHERE delivery_state = 'FAILED'",
            Integer.class
        );
        assertThat(failedCount).isEqualTo(1);

        // Execute Runbook Redrive Procedure: Reset status to PENDING
        int redriven = auditDispatcher.redriveFailedAuditEvents();
        assertThat(redriven).isEqualTo(1);

        // Verify state is reset to PENDING with attempt_count 0.
        Integer pendingCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_outbox WHERE delivery_state = 'PENDING' AND attempt_count = 0",
            Integer.class
        );
        assertThat(pendingCount).isEqualTo(1);

        // Dispatcher executes and successfully marks DELIVERED
        int dispatched = auditDispatcher.dispatchPendingAuditEvents();
        assertThat(dispatched).isEqualTo(1);
        verify(auditStore).store(any(AuditEvent.class));

        Integer deliveredCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_outbox WHERE delivery_state = 'DELIVERED'",
            Integer.class
        );
        assertThat(deliveredCount).isEqualTo(1);
    }

    @Test
    void runbookProcedure_rehearseEmailOutboxDeadLetterRedrive() {
        UUID eventId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        String plainEmail = "client-ops@example.com";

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

        // Simulate 3 exhausted attempts transitioning to dead-letter FAILED state
        jdbc.update(
            "UPDATE email_outbox SET delivery_state = 'FAILED', attempt_count = 3 WHERE event_id = ?",
            eventId
        );

        Integer failedCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM email_outbox WHERE delivery_state = 'FAILED'",
            Integer.class
        );
        assertThat(failedCount).isEqualTo(1);

        // Execute Runbook Redrive Procedure: Reset status to PENDING
        int redriven = emailDispatcher.redriveFailedEmails();
        assertThat(redriven).isEqualTo(1);

        Integer pendingCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM email_outbox WHERE delivery_state = 'PENDING' AND attempt_count = 0",
            Integer.class
        );
        assertThat(pendingCount).isEqualTo(1);

        // Dispatcher executes and delivers via SES adapter
        int dispatched = emailDispatcher.dispatchPendingEmails();
        assertThat(dispatched).isEqualTo(1);
        verify(emailDelivery).sendNotification(
            eq(plainEmail),
            eq(EmailEventType.CLIENT_CREATED),
            eq(eventId),
            eq("corr-" + eventId)
        );

        Integer deliveredCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM email_outbox WHERE delivery_state = 'DELIVERED'",
            Integer.class
        );
        assertThat(deliveredCount).isEqualTo(1);
    }

    @Test
    void runbookProcedure_rehearseExpiredReservationReconciliation() {
        ClientId clientId = ClientId.generate();
        ClientProfile profile = new ClientProfile(
            new PersonName("Tan"),
            new PersonName("Ah Kow"),
            LocalDate.of(1990, 1, 1),
            Gender.MALE,
            new EmailAddress("tan.ops@example.com"),
            new PhoneNumber("+6581234567"),
            new PostalAddress("10 Orchard Rd", "Singapore", "Singapore", "Singapore", "238888")
        );
        Client client = Client.create(clientId, LEGAL_ENTITY_ID, AGENT_ID, profile, NOW);
        client.verify(AGENT_ID, NOW);
        clientRepository.saveAndFlush(client);

        UUID reservationId = UUID.randomUUID();
        Instant expiredAt = Instant.now().minusSeconds(60);

        // Insert an orphaned reservation whose lease expired 60 seconds ago
        jdbc.update(
            "INSERT INTO client_lifecycle_reservation " +
            "(reservation_id, client_id, legal_entity_id, requesting_actor_id, idempotency_key, status, " +
            "lease_duration_seconds, created_at, expires_at, updated_at, record_version) " +
            "VALUES (?, ?, ?, ?, ?, 'ACQUIRED', 30, ?, ?, ?, 0)",
            reservationId,
            clientId.value(),
            LEGAL_ENTITY_ID,
            AGENT_ID,
            "idemp-" + reservationId,
            java.sql.Timestamp.from(expiredAt.minusSeconds(30)),
            java.sql.Timestamp.from(expiredAt),
            java.sql.Timestamp.from(expiredAt.minusSeconds(30))
        );

        // Runbook Step 1: Verify dynamic domain check recognizes expired reservation as inactive
        boolean hasActive = reservationService.hasActiveReservations(clientId.value());
        assertThat(hasActive).isFalse();

        // Runbook Step 2: Execute SQL maintenance query to proactively mark EXPIRED
        int updated = jdbc.update(
            "UPDATE client_lifecycle_reservation " +
            "SET status = 'EXPIRED', record_version = record_version + 1 " +
            "WHERE status = 'ACQUIRED' AND expires_at < CURRENT_TIMESTAMP"
        );
        assertThat(updated).isEqualTo(1);

        String finalStatus = jdbc.queryForObject(
            "SELECT status FROM client_lifecycle_reservation WHERE reservation_id = ?",
            String.class,
            reservationId
        );
        assertThat(finalStatus).isEqualTo("EXPIRED");
    }

    @Test
    void runbookProcedure_rehearseReadinessHealthCheckProbe() throws Exception {
        var result = mvc.get().uri("/actuator/health/readiness").exchange();
        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.status").asString().isEqualTo("UP");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("\"components\"", "\"details\"");
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }
}

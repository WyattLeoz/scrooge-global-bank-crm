package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.infrastructure.usermanagement.UserManagementAuditAdapter;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AuditOutboxDispatcher;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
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
class AuditOutboxDispatcherIT {

    private static final Instant NOW = Instant.parse("2026-09-18T10:00:00Z");
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final String AGENT_ID = "agent-123";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AuditOutboxPort auditOutboxPort;

    @Autowired
    private AuthorizationAuditOutboxPort authAuditOutboxPort;

    @Autowired
    private ClientRepository clientRepository;

    @Autowired
    private AuditOutboxDispatcher dispatcher;

    @MockitoBean
    private UserManagementAuditAdapter auditStore;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE audit_event, authorization_audit_event, client CASCADE");
    }

    @Test
    void successfulDispatch_marksDeliveredAndSetsTimestamp() {
        UUID eventId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();

        AuditEvent event = new AuditEvent(
            eventId,
            "dedup-" + eventId,
            "corr-" + eventId,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            clientId,
            AuditAction.CREATE,
            AuditOutcome.SUCCESS,
            NOW,
            new EncryptedPayload("key-1", "cipher".getBytes(StandardCharsets.UTF_8))
        );
        auditOutboxPort.append(event);

        assertThat(count("audit_outbox WHERE delivery_state = 'PENDING'")).isEqualTo(1);

        int dispatched = dispatcher.dispatchPendingAuditEvents();
        assertThat(dispatched).isEqualTo(1);

        verify(auditStore).store(any(AuditEvent.class));

        assertThat(count("audit_outbox WHERE delivery_state = 'DELIVERED'")).isEqualTo(1);
        assertThat(count("audit_outbox WHERE delivery_state = 'PENDING'")).isZero();

        Integer attempts = jdbc.queryForObject(
            "SELECT attempt_count FROM audit_outbox WHERE event_id = ?",
            Integer.class,
            eventId
        );
        assertThat(attempts).isEqualTo(1);

        Timestamp deliveredAt = jdbc.queryForObject(
            "SELECT delivered_at FROM audit_outbox WHERE event_id = ?",
            Timestamp.class,
            eventId
        );
        assertThat(deliveredAt).isNotNull();

        // Second dispatch does not re-process delivered event
        int reprocessed = dispatcher.dispatchPendingAuditEvents();
        assertThat(reprocessed).isZero();
    }

    @Test
    void transientFailure_incrementsAttemptsAndSetsExponentialBackoff() {
        UUID eventId = UUID.randomUUID();
        AuditEvent event = sampleEvent(eventId);
        auditOutboxPort.append(event);

        doThrow(new AuditStoreException("Simulated transient network glitch"))
            .when(auditStore).store(any(AuditEvent.class));

        int dispatched = dispatcher.dispatchPendingAuditEvents();
        assertThat(dispatched).isEqualTo(1);

        assertThat(count("audit_outbox WHERE delivery_state = 'PENDING'")).isEqualTo(1);
        assertThat(count("audit_outbox WHERE attempt_count = 1")).isEqualTo(1);

        Timestamp availableAt = jdbc.queryForObject(
            "SELECT available_at FROM audit_outbox WHERE event_id = ?",
            Timestamp.class,
            eventId
        );
        assertThat(availableAt).isNotNull();
        assertThat(availableAt.toInstant()).isAfter(NOW);
    }

    @Test
    void permanentFailureAfterMaxAttempts_marksFailed() {
        UUID eventId = UUID.randomUUID();
        AuditEvent event = sampleEvent(eventId);
        auditOutboxPort.append(event);

        // Pre-set attempt_count = 2
        jdbc.update("UPDATE audit_outbox SET attempt_count = 2 WHERE event_id = ?", eventId);

        doThrow(new AuditStoreException("Permanent store error"))
            .when(auditStore).store(any(AuditEvent.class));

        int dispatched = dispatcher.dispatchPendingAuditEvents();
        assertThat(dispatched).isEqualTo(1);

        assertThat(count("audit_outbox WHERE delivery_state = 'FAILED'")).isEqualTo(1);
        assertThat(count("audit_outbox WHERE attempt_count = 3")).isEqualTo(1);
    }

    @Test
    void redrive_resetsFailedToPendingAndAllowsSubsequentSuccessfulDispatch() {
        UUID eventId = UUID.randomUUID();
        AuditEvent event = sampleEvent(eventId);
        auditOutboxPort.append(event);

        jdbc.update("UPDATE audit_outbox SET delivery_state = 'FAILED', attempt_count = 3 WHERE event_id = ?", eventId);
        assertThat(count("audit_outbox WHERE delivery_state = 'FAILED'")).isEqualTo(1);

        int redriven = dispatcher.redriveFailedAuditEvents();
        assertThat(redriven).isEqualTo(1);

        assertThat(count("audit_outbox WHERE delivery_state = 'PENDING'")).isEqualTo(1);
        assertThat(count("audit_outbox WHERE attempt_count = 0")).isEqualTo(1);

        // Now dispatch succeeds
        int dispatched = dispatcher.dispatchPendingAuditEvents();
        assertThat(dispatched).isEqualTo(1);
        assertThat(count("audit_outbox WHERE delivery_state = 'DELIVERED'")).isEqualTo(1);
    }

    @Test
    void authorizationAuditOutbox_dispatchesAndTransitionsSuccessfully() {
        UUID eventId = UUID.randomUUID();
        AuthorizationAuditEvent authEvent = new AuthorizationAuditEvent(
            eventId,
            "dedup-auth-" + eventId,
            "corr-auth-" + eventId,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            AuthorizationAuditOutcome.DENIED,
            "ROLE_NOT_AUTHORIZED",
            NOW
        );
        authAuditOutboxPort.append(authEvent);

        assertThat(count("authorization_audit_outbox WHERE delivery_state = 'PENDING'")).isEqualTo(1);

        int dispatched = dispatcher.dispatchPendingAuthorizationAuditEvents();
        assertThat(dispatched).isEqualTo(1);

        verify(auditStore).store(any(AuthorizationAuditEvent.class));
        assertThat(count("authorization_audit_outbox WHERE delivery_state = 'DELIVERED'")).isEqualTo(1);
    }

    @Test
    void externalFailureDoesNotRollbackCommittedBusinessData() {
        // Business operation persists client and audit outbox record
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

        AuditEvent event = sampleEvent(UUID.randomUUID());
        auditOutboxPort.append(event);

        // External audit store fails
        doThrow(new AuditStoreException("Shared audit owner outage"))
            .when(auditStore).store(any(AuditEvent.class));

        dispatcher.dispatchPendingAuditEvents();

        // Business data is untouched and safely retained (LCC11, LCC14)
        assertThat(clientRepository.findByClientId(clientId.value())).isPresent();
    }

    private AuditEvent sampleEvent(UUID eventId) {
        return new AuditEvent(
            eventId,
            "dedup-" + eventId,
            "corr-" + eventId,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            UUID.randomUUID(),
            AuditAction.UPDATE,
            AuditOutcome.SUCCESS,
            NOW,
            new EncryptedPayload("key-1", "cipher".getBytes(StandardCharsets.UTF_8))
        );
    }

    private int count(String tableAndWhere) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM " + tableAndWhere, Integer.class);
        return count == null ? 0 : count;
    }
}

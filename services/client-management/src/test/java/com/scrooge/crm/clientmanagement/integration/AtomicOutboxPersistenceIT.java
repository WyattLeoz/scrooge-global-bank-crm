package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEvent;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.notification.EmailRecipient;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.notification.NotificationOutboxPort;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.client.SingaporeRegionPolicy;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@ExtendWith(OutputCaptureExtension.class)
class AtomicOutboxPersistenceIT {

    private static final Instant NOW = Instant.parse("2026-09-15T00:00:00Z");
    private static final byte[] SYNTHETIC_CIPHERTEXT = {12, 34, 56, 78};

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    private final AuditOutboxPort audits;
    private final NotificationOutboxPort notifications;
    private final AuthorizationAuditOutboxPort authorizationAudits;
    private final ClientRepository clients;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    @Autowired
    AtomicOutboxPersistenceIT(
        AuditOutboxPort audits,
        NotificationOutboxPort notifications,
        AuthorizationAuditOutboxPort authorizationAudits,
        ClientRepository clients,
        JdbcTemplate jdbc,
        TransactionTemplate transactions
    ) {
        this.audits = audits;
        this.notifications = notifications;
        this.authorizationAudits = authorizationAudits;
        this.clients = clients;
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    @BeforeEach
    void clearDatabase() {
        jdbc.update("DELETE FROM audit_outbox");
        jdbc.update("DELETE FROM email_outbox");
        jdbc.update("DELETE FROM authorization_audit_outbox");
        truncateAppendOnlyTables();
        clients.deleteAll();
    }

    @Test
    void businessDataAndBothOutboxIntentsCommitAtomically(CapturedOutput output) {
        Client client = client();

        transactions.executeWithoutResult(status -> {
            clients.saveAndFlush(client);
            audits.append(audit(client.clientId().value(), UUID.randomUUID(), "audit:create:1"));
            notifications.append(email(client.clientId().value(), UUID.randomUUID(), "email:create:1"));
        });

        assertThat(clients.count()).isEqualTo(1);
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("audit_outbox")).isEqualTo(1);
        assertThat(count("email_event")).isEqualTo(1);
        assertThat(count("email_recipient")).isEqualTo(1);
        assertThat(count("email_outbox")).isEqualTo(1);
        assertThat(singleString("SELECT delivery_state FROM audit_outbox")).isEqualTo("PENDING");
        assertThat(singleInteger("SELECT attempt_count FROM email_outbox")).isZero();
        assertThat(output).doesNotContain("person@example.com");
    }

    @Test
    void businessDataRollsBackWhenLocalIntentCannotPersist() {
        UUID existingClientId = UUID.randomUUID();
        audits.append(audit(existingClientId, UUID.randomUUID(), "audit:create:duplicate"));
        long clientsBefore = clients.count();

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            Client client = client();
            clients.saveAndFlush(client);
            audits.append(audit(client.clientId().value(), UUID.randomUUID(), "audit:create:duplicate"));
        })).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(clients.count()).isEqualTo(clientsBefore);
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("audit_outbox")).isEqualTo(1);
    }

    @Test
    void eventIdsAndDeduplicationKeysAreUnique() {
        UUID auditId = UUID.randomUUID();
        audits.append(audit(UUID.randomUUID(), auditId, "audit:unique:1"));

        assertThatThrownBy(() -> audits.append(audit(UUID.randomUUID(), auditId, "audit:unique:2")))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> audits.append(audit(UUID.randomUUID(), UUID.randomUUID(), "audit:unique:1")))
            .isInstanceOf(DataIntegrityViolationException.class);

        UUID emailId = UUID.randomUUID();
        notifications.append(email(UUID.randomUUID(), emailId, "email:unique:1"));

        assertThatThrownBy(() -> notifications.append(email(UUID.randomUUID(), emailId, "email:unique:2")))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> notifications.append(email(
            UUID.randomUUID(), UUID.randomUUID(), "email:unique:1"
        ))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void eventHistoryAndCapturedRecipientsAreAppendOnly() {
        AuditEvent audit = audit(UUID.randomUUID(), UUID.randomUUID(), "audit:append-only:1");
        EmailEvent email = email(UUID.randomUUID(), UUID.randomUUID(), "email:append-only:1");
        audits.append(audit);
        notifications.append(email);

        assertThatThrownBy(() -> jdbc.update(
            "UPDATE audit_event SET outcome = 'FAILED' WHERE event_id = ?", audit.eventId()
        )).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
            "DELETE FROM email_recipient WHERE email_event_id = ?", email.eventId()
        )).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
            "DELETE FROM email_event WHERE event_id = ?", email.eventId()
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void deniedAuthorizationAuditIsMinimalDurableAndAppendOnly() {
        UUID eventId = UUID.randomUUID();
        authorizationAudits.append(new AuthorizationAuditEvent(
            eventId,
            "authorization:" + eventId,
            "correlation-auth-1",
            "entity-sg",
            "cognito-sub",
            AuthorizationAuditOutcome.DENIED,
            "ACCOUNT_NOT_ACTIVE",
            NOW
        ));

        assertThat(count("authorization_audit_event")).isEqualTo(1);
        assertThat(count("authorization_audit_outbox")).isEqualTo(1);
        assertThat(singleString("SELECT reason FROM authorization_audit_event"))
            .isEqualTo("ACCOUNT_NOT_ACTIVE");
        assertThat(columns("authorization_audit_event"))
            .doesNotContain("token", "origin_jti", "auth_time", "role", "account_status");
        assertThatThrownBy(() -> jdbc.update(
            "UPDATE authorization_audit_event SET reason = 'OTHER' WHERE event_id = ?", eventId
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    private void truncateAppendOnlyTables() {
        jdbc.execute("ALTER TABLE audit_event DISABLE TRIGGER audit_event_append_only");
        jdbc.execute("ALTER TABLE email_recipient DISABLE TRIGGER email_recipient_append_only");
        jdbc.execute("ALTER TABLE email_event DISABLE TRIGGER email_event_append_only");
        jdbc.execute("ALTER TABLE authorization_audit_event DISABLE TRIGGER authorization_audit_event_append_only");
        try {
            jdbc.update("DELETE FROM email_recipient");
            jdbc.update("DELETE FROM audit_event");
            jdbc.update("DELETE FROM email_event");
            jdbc.update("DELETE FROM authorization_audit_event");
        } finally {
            jdbc.execute("ALTER TABLE audit_event ENABLE TRIGGER audit_event_append_only");
            jdbc.execute("ALTER TABLE email_recipient ENABLE TRIGGER email_recipient_append_only");
            jdbc.execute("ALTER TABLE email_event ENABLE TRIGGER email_event_append_only");
            jdbc.execute("ALTER TABLE authorization_audit_event ENABLE TRIGGER authorization_audit_event_append_only");
        }
    }

    private AuditEvent audit(UUID clientId, UUID eventId, String deduplicationKey) {
        return new AuditEvent(
            eventId,
            deduplicationKey,
            "correlation-1",
            "entity-sg",
            "agent-1",
            clientId,
            AuditAction.CREATE,
            AuditOutcome.SUCCESS,
            NOW,
            encryptedPayload()
        );
    }

    private EmailEvent email(UUID clientId, UUID eventId, String deduplicationKey) {
        return new EmailEvent(
            eventId,
            deduplicationKey,
            "correlation-1",
            "entity-sg",
            "agent-1",
            clientId,
            EmailEventType.CLIENT_CREATED,
            NOW,
            List.of(new EmailRecipient(UUID.randomUUID(), "a".repeat(64), encryptedPayload()))
        );
    }

    private EncryptedPayload encryptedPayload() {
        return new EncryptedPayload("test-key", SYNTHETIC_CIPHERTEXT);
    }

    private Client client() {
        PostalAddress address = new SingaporeRegionPolicy("Singapore", "Singapore").validate(new PostalAddress(
            "1 Marina Boulevard",
            "Singapore",
            "Singapore",
            "Singapore",
            "018989"
        ));
        ClientProfile profile = new ClientProfile(
            PersonName.of("Jane", "firstName"),
            PersonName.of("Tan", "lastName"),
            LocalDate.of(1990, 1, 1),
            Gender.FEMALE,
            new EmailAddress("person@example.com"),
            new PhoneNumber("+6581234567"),
            address
        );
        return Client.create(ClientId.generate(), "entity-sg", "agent-1", profile, NOW);
    }

    private long count(String table) {
        Long value = jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return value == null ? 0 : value;
    }

    private String singleString(String sql) {
        return jdbc.queryForObject(sql, String.class);
    }

    private int singleInteger(String sql) {
        Integer value = jdbc.queryForObject(sql, Integer.class);
        return value == null ? -1 : value;
    }

    private List<String> columns(String table) {
        return jdbc.queryForList("""
            SELECT column_name
            FROM information_schema.columns
            WHERE table_schema = 'client_management' AND table_name = ?
            """, String.class, table);
    }
}

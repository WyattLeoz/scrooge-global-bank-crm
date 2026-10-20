package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import com.scrooge.crm.clientmanagement.domain.client.VerificationStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class ClientUpdateIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final UUID OTHER_AGENT_USER_ID = UUID.fromString("9e7759cc-9b26-5c55-ab93-db6e9e45cfc2");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    private final MockMvcTester mvc;
    private final ClientRepository clients;
    private final JdbcTemplate jdbc;

    @Autowired
    ClientUpdateIT(MockMvcTester mvc, ClientRepository clients, JdbcTemplate jdbc) {
        this.mvc = mvc;
        this.clients = clients;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void setupMocksAndDatabase() {
        jdbc.update("DELETE FROM audit_outbox");
        jdbc.update("DELETE FROM email_outbox");
        jdbc.update("DELETE FROM authorization_audit_outbox");
        truncateAppendOnlyTables();
        clients.deleteAll();

        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true,
            AGENT_USER_ID,
            UserRole.AGENT,
            UserAccountStatus.ACTIVE,
            null,
            Instant.parse("2026-09-18T06:00:00Z")
        ));
    }

    @Test
    void validUpdatePersistsChangesAndEmitsAuditAndSingleEmail() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        String payload = """
            {
              "recordVersion": 0,
              "firstName": "Janet",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+65 89990000",
              "address": "12 Marina View, #20-01",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018961"
            }
            """;

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-update-1")
            .header("X-Legal-Entity-ID", LEGAL_ENTITY_ID)
            .with(agentAuth(AGENT_USER_ID.toString(), "client-management/clients.write"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.firstName").asString().isEqualTo("Janet");
        assertThat(result).bodyJson().extractingPath("$.phoneNumber").asString().isEqualTo("+6589990000");
        assertThat(result).bodyJson().extractingPath("$.recordVersion").asNumber().isEqualTo(1);

        assertThat(count("audit_outbox")).isEqualTo(1);
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("email_outbox")).isEqualTo(1);
        assertThat(count("email_event")).isEqualTo(1);
        assertThat(count("email_recipient")).isEqualTo(1);
    }

    @Test
    void emailChangeEmitsNotificationToBothOldAndNewAddresses() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        String payload = """
            {
              "recordVersion": 0,
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.new@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983"
            }
            """;

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-update-email")
            .header("X-Legal-Entity-ID", LEGAL_ENTITY_ID)
            .with(agentAuth(AGENT_USER_ID.toString(), "client-management/clients.write"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.email").asString().isEqualTo("jane.new@example.com");

        assertThat(count("audit_outbox")).isEqualTo(1);
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("email_outbox")).isEqualTo(1);
        assertThat(count("email_event")).isEqualTo(1);
        assertThat(count("email_recipient")).isEqualTo(2);
    }

    @Test
    void normalizedNoOpProducesZeroAuditAndZeroEmailOutboxRecords() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        // Same normalized values with varied whitespace/casing
        String payload = """
            {
              "recordVersion": 0,
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "  JANE.TAN@example.com  ",
              "phoneNumber": "+65 8123 4567",
              "address": "10 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983"
            }
            """;

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-update-noop")
            .header("X-Legal-Entity-ID", LEGAL_ENTITY_ID)
            .with(agentAuth(AGENT_USER_ID.toString(), "client-management/clients.write"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.recordVersion").asNumber().isEqualTo(0);

        assertThat(count("audit_outbox")).isZero();
        assertThat(count("email_outbox")).isZero();
    }

    @Test
    void staleVersionReturns409Conflict() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        String payload = """
            {
              "recordVersion": 99,
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983"
            }
            """;

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-update-stale")
            .header("X-Legal-Entity-ID", LEGAL_ENTITY_ID)
            .with(agentAuth(AGENT_USER_ID.toString(), "client-management/clients.write"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("stale-version");
        assertThat(count("audit_outbox")).isZero();
    }

    @Test
    void duplicateEmailWithinEntityReturns409Conflict() {
        UUID client1 = UUID.randomUUID();
        persistClient(client1, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        UUID client2 = UUID.randomUUID();
        ClientProfile profile2 = new ClientProfile(
            new PersonName("Bob"),
            new PersonName("Lee"),
            LocalDate.of(1985, 5, 20),
            Gender.MALE,
            new EmailAddress("bob.lee@example.com"),
            new PhoneNumber("+6582345678"),
            new PostalAddress("20 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018984")
        );
        Client c2 = Client.create(new ClientId(client2), LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), profile2, Instant.parse("2026-09-18T10:00:00Z"));
        clients.saveAndFlush(c2);

        // Try updating client2's email to client1's email ("jane.tan@example.com")
        String payload = """
            {
              "recordVersion": 0,
              "firstName": "Bob",
              "lastName": "Lee",
              "dateOfBirth": "1985-05-20",
              "gender": "Male",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6582345678",
              "address": "20 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018984"
            }
            """;

        var result = mvc.put().uri("/api/v1/clients/" + client2)
            .header(CorrelationIdFilter.HEADER, "req-update-dup-email")
            .header("X-Legal-Entity-ID", LEGAL_ENTITY_ID)
            .with(agentAuth(AGENT_USER_ID.toString(), "client-management/clients.write"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-conflict");
    }

    @Test
    void duplicatePhoneWithinEntityReturns409Conflict() {
        UUID client1 = UUID.randomUUID();
        persistClient(client1, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        UUID client2 = UUID.randomUUID();
        ClientProfile profile2 = new ClientProfile(
            new PersonName("Bob"),
            new PersonName("Lee"),
            LocalDate.of(1985, 5, 20),
            Gender.MALE,
            new EmailAddress("bob.lee@example.com"),
            new PhoneNumber("+6582345678"),
            new PostalAddress("20 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018984")
        );
        Client c2 = Client.create(new ClientId(client2), LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), profile2, Instant.parse("2026-09-18T10:00:00Z"));
        clients.saveAndFlush(c2);

        // Try updating client2's phone to client1's phone ("+6581234567")
        String payload = """
            {
              "recordVersion": 0,
              "firstName": "Bob",
              "lastName": "Lee",
              "dateOfBirth": "1985-05-20",
              "gender": "Male",
              "email": "bob.lee@example.com",
              "phoneNumber": "+65 8123 4567",
              "address": "20 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018984"
            }
            """;

        var result = mvc.put().uri("/api/v1/clients/" + client2)
            .header(CorrelationIdFilter.HEADER, "req-update-dup-phone")
            .header("X-Legal-Entity-ID", LEGAL_ENTITY_ID)
            .with(agentAuth(AGENT_USER_ID.toString(), "client-management/clients.write"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-conflict");
    }

    @Test
    void editingApprovedClientRequiresFreshVerification() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        String payload = """
            {
              "recordVersion": 0,
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "88 Shenton Way",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "068811"
            }
            """;

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-update-approved")
            .header("X-Legal-Entity-ID", LEGAL_ENTITY_ID)
            .with(agentAuth(AGENT_USER_ID.toString(), "client-management/clients.write"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("INACTIVE");
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").asString().isEqualTo("UNVERIFIED");

        Map<String, Object> row = jdbc.queryForMap("SELECT lifecycle, verification_status, verified_by, verified_at, verified_profile_version FROM client WHERE client_id = ?", clientId);
        assertThat(row.get("lifecycle")).isEqualTo("INACTIVE");
        assertThat(row.get("verification_status")).isEqualTo("UNVERIFIED");
        assertThat(row.get("verified_by")).isNull();
        assertThat(row.get("verified_at")).isNull();
        assertThat(row.get("verified_profile_version")).isNull();
    }

    @Test
    void wrongOwnerReturns404NotFound() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        String payload = """
            {
              "recordVersion": 0,
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983"
            }
            """;

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-update-wrong-owner")
            .header("X-Legal-Entity-ID", LEGAL_ENTITY_ID)
            .with(agentAuth(AGENT_USER_ID.toString(), "client-management/clients.write"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
    }

    @Test
    void wrongEntityReturns404NotFound() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), "OTHER-ENTITY", ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        String payload = """
            {
              "recordVersion": 0,
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983"
            }
            """;

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-update-wrong-entity")
            .header("X-Legal-Entity-ID", LEGAL_ENTITY_ID)
            .with(agentAuth(AGENT_USER_ID.toString(), "client-management/clients.write"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
    }

    @Test
    void softDeletedClientReturns404NotFound() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.DELETED, VerificationStatus.UNVERIFIED);

        String payload = """
            {
              "recordVersion": 0,
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983"
            }
            """;

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-update-deleted")
            .header("X-Legal-Entity-ID", LEGAL_ENTITY_ID)
            .with(agentAuth(AGENT_USER_ID.toString(), "client-management/clients.write"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
    }

    @Test
    void nonAgentRoleReturns403Forbidden() {
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true,
            AGENT_USER_ID,
            UserRole.ADMIN,
            UserAccountStatus.ACTIVE,
            null,
            Instant.parse("2026-09-18T06:00:00Z")
        ));

        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        String payload = """
            {
              "recordVersion": 0,
              "firstName": "Janet",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983"
            }
            """;

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-update-non-agent")
            .header("X-Legal-Entity-ID", LEGAL_ENTITY_ID)
            .with(agentAuth("admin-user", "client-management/clients.write"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(count("authorization_audit_event")).isEqualTo(1);
    }

    @Test
    void requestWithoutWriteScopeReturns403Forbidden() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        String payload = """
            {
              "recordVersion": 0,
              "firstName": "Janet",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983"
            }
            """;

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-update-read-scope")
            .header("X-Legal-Entity-ID", LEGAL_ENTITY_ID)
            .with(agentAuth(AGENT_USER_ID.toString(), "client-management/clients.read"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    private Client persistClient(UUID clientId, String owningAgentId, String legalEntityId, ClientLifecycle lifecycle, VerificationStatus status) {
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"),
            new PersonName("Tan"),
            LocalDate.of(1990, 1, 15),
            Gender.FEMALE,
            new EmailAddress("jane.tan@example.com"),
            new PhoneNumber("+6581234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
        Instant now = Instant.parse("2026-09-18T10:00:00Z");
        Client client = Client.create(new ClientId(clientId), legalEntityId, owningAgentId, profile, now);
        client = clients.saveAndFlush(client);
        if (lifecycle == ClientLifecycle.DELETED) {
            jdbc.update("UPDATE client SET lifecycle = 'DELETED', deleted_at = NOW() WHERE client_id = ?", clientId);
        } else if (lifecycle == ClientLifecycle.ACTIVE && status == VerificationStatus.APPROVED) {
            jdbc.update("UPDATE client SET lifecycle = 'ACTIVE', verification_status = 'APPROVED', verified_by = ?, verified_at = NOW(), verified_profile_version = 0 WHERE client_id = ?", owningAgentId, clientId);
        }
        return clients.findById(client.recordId()).orElse(client);
    }

    private RequestPostProcessor agentAuth(String subject, String scope) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity(
                subject,
                "jti-" + subject,
                Instant.parse("2026-09-18T06:00:00Z"),
                "test-frontend-client",
                Set.of(scope)
            ),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_" + scope))
        ));
    }

    private long count(String table) {
        Long value = jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return value == null ? 0 : value;
    }

    private void truncateAppendOnlyTables() {
        jdbc.execute("ALTER TABLE audit_event DISABLE TRIGGER audit_event_append_only");
        jdbc.execute("ALTER TABLE email_recipient DISABLE TRIGGER email_recipient_append_only");
        jdbc.execute("ALTER TABLE email_event DISABLE TRIGGER email_event_append_only");
        jdbc.execute("ALTER TABLE authorization_audit_event DISABLE TRIGGER authorization_audit_event_append_only");
        try {
            jdbc.execute("TRUNCATE TABLE audit_event, email_recipient, email_event, authorization_audit_event CASCADE");
        } finally {
            jdbc.execute("ALTER TABLE audit_event ENABLE TRIGGER audit_event_append_only");
            jdbc.execute("ALTER TABLE email_recipient ENABLE TRIGGER email_recipient_append_only");
            jdbc.execute("ALTER TABLE email_event ENABLE TRIGGER email_event_append_only");
            jdbc.execute("ALTER TABLE authorization_audit_event ENABLE TRIGGER authorization_audit_event_append_only");
        }
    }
}

package com.scrooge.crm.clientmanagement.integration;

import com.scrooge.crm.clientmanagement.support.TestClients;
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
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class ClientCreationIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    private final MockMvcTester mvc;
    private final ClientRepository clients;
    private final JdbcTemplate jdbc;

    @Autowired
    ClientCreationIT(MockMvcTester mvc, ClientRepository clients, JdbcTemplate jdbc) {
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
    void successfulClientCreationPersistsClientAndAllOutboxRecords() {
        String payload = """
            {
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard, Tower 2",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S0001001D"
            }
            """;

        var result = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .header(CorrelationIdFilter.HEADER, "corr-create-it-1")
            .header("X-CRM-User-Initiated", "true")
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).hasHeader(CorrelationIdFilter.HEADER, "corr-create-it-1");
        assertThat(result).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("INACTIVE");
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").asString().isEqualTo("UNVERIFIED");
        assertThat(result).bodyJson().extractingPath("$.legalEntityId").asString().isEqualTo(LEGAL_ENTITY_ID);
        assertThat(result).bodyJson().extractingPath("$.owningAgentId").asString().isEqualTo(AGENT_USER_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.email").asString().isEqualTo("jane.tan@example.com");
        assertThat(result).bodyJson().extractingPath("$.phoneNumber").asString().isEqualTo("+6581234567");

        String location = result.getResponse().getHeader("Location");
        assertThat(location).startsWith("/api/v1/clients/");
        String clientIdString = location.substring("/api/v1/clients/".length());

        // Verify client table persistence
        Client saved = clients.findByLegalEntityIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID,
            UUID.fromString(clientIdString),
            ClientLifecycle.DELETED
        ).orElseThrow();
        assertThat(saved.lifecycle()).isEqualTo(ClientLifecycle.INACTIVE);
        assertThat(saved.verificationStatus()).isEqualTo(VerificationStatus.UNVERIFIED);
        assertThat(saved.recordVersion()).isZero();

        // Verify audit event and outbox
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("audit_outbox")).isEqualTo(1);
        String auditAction = jdbc.queryForObject("SELECT action FROM audit_event", String.class);
        assertThat(auditAction).isEqualTo("CREATE");
        byte[] auditCiphertext = jdbc.queryForObject("SELECT encrypted_change_data FROM audit_event", byte[].class);
        assertThat(auditCiphertext).isNotEmpty();
        assertThat(new String(auditCiphertext)).doesNotContain("jane.tan@example.com");

        // Verify email event and outbox
        assertThat(count("email_event")).isEqualTo(1);
        assertThat(count("email_recipient")).isEqualTo(1);
        assertThat(count("email_outbox")).isEqualTo(1);
        String emailEventType = jdbc.queryForObject("SELECT event_type FROM email_event", String.class);
        assertThat(emailEventType).isEqualTo("CLIENT_CREATED");
        byte[] recipientCiphertext = jdbc.queryForObject("SELECT encrypted_address FROM email_recipient", byte[].class);
        assertThat(recipientCiphertext).isNotEmpty();
        assertThat(new String(recipientCiphertext)).doesNotContain("jane.tan@example.com");
    }

    @Test
    void duplicateEmailWithinSameLegalEntityReturns409Conflict() {
        String payload = """
            {
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard, Tower 2",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S0001002B"
            }
            """;

        // First creation succeeds
        mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        // Second creation with same email returns 409
        String duplicateEmailPayload = """
            {
              "firstName": "Janet",
              "lastName": "Tan",
              "dateOfBirth": "1992-05-20",
              "gender": "Female",
              "email": "JANE.TAN@example.com",
              "phoneNumber": "+6589998888",
              "address": "20 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S0001003J"
            }
            """;

        var conflictResult = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(duplicateEmailPayload)
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(conflictResult).hasStatus(HttpStatus.CONFLICT);
        assertThat(conflictResult).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-conflict");
        assertThat(conflictResult).bodyJson().extractingPath("$.detail").asString().contains("email");
    }

    @Test
    void duplicatePhoneWithinSameLegalEntityReturns409Conflict() {
        String payload = """
            {
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard, Tower 2",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S0001004I"
            }
            """;

        // First creation succeeds
        mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        // Second creation with same phone returns 409
        String duplicatePhonePayload = """
            {
              "firstName": "Bob",
              "lastName": "Lee",
              "dateOfBirth": "1985-08-10",
              "gender": "Male",
              "email": "bob.lee@example.com",
              "phoneNumber": "+6581234567",
              "address": "20 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S0001005G"
            }
            """;

        var conflictResult = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(duplicatePhonePayload)
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(conflictResult).hasStatus(HttpStatus.CONFLICT);
        assertThat(conflictResult).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-conflict");
        assertThat(conflictResult).bodyJson().extractingPath("$.detail").asString().contains("phone");
    }

    @Test
    void sameEmailInDifferentLegalEntityAllowed() {
        // Pre-populate another legal entity with the same email
        Client otherEntityClient = TestClients.create(
            ClientId.generate(),
            "OTHER-LEGAL-ENTITY",
            AGENT_USER_ID.toString(),
            new ClientProfile(
                PersonName.of("Other", "firstName"),
                PersonName.of("User", "lastName"),
                LocalDate.of(1988, 3, 15),
                Gender.FEMALE,
                new EmailAddress("jane.tan@example.com"),
                new PhoneNumber("+6589999999"),
                new PostalAddress(
                    "50 Other Road",
                    "Singapore",
                    "Singapore",
                    "Singapore",
                    "018983"
                )
            ),
            Instant.now()
        );
        clients.saveAndFlush(otherEntityClient);

        // Now post client to SG-TEST-ENTITY with the same email
        String payload = """
            {
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard, Tower 2",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S0001006E"
            }
            """;

        var result = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(clients.count()).isEqualTo(2);
    }

    @Test
    void invalidPayloadReturns400BadRequest() {
        // Underage: 10 years old
        String underagePayload = """
            {
              "firstName": "Kid",
              "lastName": "Tan",
              "dateOfBirth": "2016-01-15",
              "gender": "Male",
              "email": "kid@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S0001007C"
            }
            """;

        var result = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(underagePayload)
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("validation-error");
    }

    @ParameterizedTest
    @ValueSource(strings = {"91234567", "+65 9123 4567", "+65-9123-4567", "6591234567"})
    void phoneNumberOutsideInternationalFormReturns400(String phone) {
        String payload = """
            {
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "%s",
              "address": "10 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S0001001D"
            }
            """.formatted(phone);

        var result = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("validation-error");
        assertThat(count("client")).isZero();
    }

    @Test
    void unauthenticatedRequestReturns401Unauthorized() {
        String payload = """
            {
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard, Tower 2",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S0001008A"
            }
            """;

        var result = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("authentication-required");
    }

    @Test
    void insufficientScopeReturns403Forbidden() {
        String payload = """
            {
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard, Tower 2",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S0001009Z"
            }
            """;

        var result = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    @Test
    void deniedAuthorizationAuditsEventAndOutbox() {
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            false,
            null,
            null,
            null,
            com.scrooge.crm.clientmanagement.domain.security.AuthorizationDenialReason.ACCOUNT_NOT_ACTIVE,
            Instant.parse("2026-09-18T06:00:00Z")
        ));

        String payload = """
            {
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard, Tower 2",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S0001010C"
            }
            """;

        var result = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(count("authorization_audit_event")).isEqualTo(1);
        assertThat(count("authorization_audit_outbox")).isEqualTo(1);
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

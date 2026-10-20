package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.Client;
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
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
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
class ClientSearchIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final String OTHER_ENTITY_ID = "MY-TEST-ENTITY";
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
    ClientSearchIT(MockMvcTester mvc, ClientRepository clients, JdbcTemplate jdbc) {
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
    void listClientsReturnsOwningAgentActiveAndInactiveClientsExcludingDeleted() {
        UUID activeClient = UUID.randomUUID();
        UUID inactiveClient = UUID.randomUUID();
        UUID deletedClient = UUID.randomUUID();
        UUID otherAgentClient = UUID.randomUUID();
        UUID otherEntityClient = UUID.randomUUID();

        persistClient(activeClient, "Alice", "Wong", "alice@example.com", "+6581111111", AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, Instant.parse("2026-09-18T10:00:00Z"));
        persistClient(inactiveClient, "Bob", "Lee", "bob@example.com", "+6582222222", AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, Instant.parse("2026-09-18T09:00:00Z"));
        persistClient(deletedClient, "Charlie", "Deleted", "charlie@example.com", "+6583333333", AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.DELETED, Instant.parse("2026-09-18T08:00:00Z"));
        persistClient(otherAgentClient, "David", "OtherAgent", "david@example.com", "+6584444444", OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, Instant.parse("2026-09-18T07:00:00Z"));
        persistClient(otherEntityClient, "Eve", "OtherEntity", "eve@example.com", "+6585555555", AGENT_USER_ID.toString(), OTHER_ENTITY_ID, ClientLifecycle.ACTIVE, Instant.parse("2026-09-18T06:00:00Z"));

        var result = mvc.get().uri("/api/v1/clients")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.items").asArray().hasSize(2);
        assertThat(result).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(activeClient.toString());
        assertThat(result).bodyJson().extractingPath("$.items[0].lifecycle").asString().isEqualTo("ACTIVE");
        assertThat(result).bodyJson().extractingPath("$.items[1].clientId").asString().isEqualTo(inactiveClient.toString());
        assertThat(result).bodyJson().extractingPath("$.items[1].lifecycle").asString().isEqualTo("INACTIVE");
        assertThat(result).bodyJson().extractingPath("$.page.totalElements").asNumber().isEqualTo(2);
        assertThat(result).bodyJson().extractingPath("$.page.totalPages").asNumber().isEqualTo(1);
    }

    @Test
    void listClientsWithLifecycleFilter() {
        UUID activeClient = UUID.randomUUID();
        UUID inactiveClient = UUID.randomUUID();
        persistClient(activeClient, "Alice", "Wong", "alice@example.com", "+6581111111", AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, Instant.parse("2026-09-18T10:00:00Z"));
        persistClient(inactiveClient, "Bob", "Lee", "bob@example.com", "+6582222222", AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, Instant.parse("2026-09-18T09:00:00Z"));

        var activeResult = mvc.get().uri("/api/v1/clients?lifecycle=ACTIVE")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(activeResult).hasStatus(HttpStatus.OK);
        assertThat(activeResult).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(activeResult).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(activeClient.toString());

        var inactiveResult = mvc.get().uri("/api/v1/clients?lifecycle=INACTIVE")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(inactiveResult).hasStatus(HttpStatus.OK);
        assertThat(inactiveResult).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(inactiveResult).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(inactiveClient.toString());
    }

    @Test
    void listClientsWithVerificationStatusFilter() {
        UUID approvedClient = UUID.randomUUID();
        UUID unverifiedClient = UUID.randomUUID();
        persistClient(approvedClient, "Alice", "Wong", "alice@example.com", "+6581111111", AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, Instant.parse("2026-09-18T10:00:00Z"));
        persistClient(unverifiedClient, "Bob", "Lee", "bob@example.com", "+6582222222", AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, Instant.parse("2026-09-18T09:00:00Z"));

        var approvedResult = mvc.get().uri("/api/v1/clients?verificationStatus=APPROVED")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(approvedResult).hasStatus(HttpStatus.OK);
        assertThat(approvedResult).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(approvedResult).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(approvedClient.toString());

        var unverifiedResult = mvc.get().uri("/api/v1/clients?verificationStatus=UNVERIFIED")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(unverifiedResult).hasStatus(HttpStatus.OK);
        assertThat(unverifiedResult).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(unverifiedResult).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(unverifiedClient.toString());
    }

    @Test
    void searchAcrossPermittedFieldsWithCaseInsensitiveAndWhitespaceNormalization() {
        UUID client1 = UUID.randomUUID();
        UUID client2 = UUID.randomUUID();
        persistClient(client1, "Jane", "Tan", "jane.tan@example.com", "+6581234567", AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, Instant.parse("2026-09-18T10:00:00Z"));
        persistClient(client2, "Robert", "Lim", "robert.lim@example.com", "+6589876543", AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, Instant.parse("2026-09-18T09:00:00Z"));

        // Search by first name
        var resultFirst = mvc.get().uri("/api/v1/clients?search=  jane  ")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(resultFirst).hasStatus(HttpStatus.OK);
        assertThat(resultFirst).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(resultFirst).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(client1.toString());

        // Search by last name (uppercase)
        var resultLast = mvc.get().uri("/api/v1/clients?search=LIM")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(resultLast).hasStatus(HttpStatus.OK);
        assertThat(resultLast).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(resultLast).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(client2.toString());

        // Search by full name
        var resultFull = mvc.get().uri("/api/v1/clients?search=Jane Tan")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(resultFull).hasStatus(HttpStatus.OK);
        assertThat(resultFull).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(resultFull).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(client1.toString());

        // Search by email substring
        var resultEmail = mvc.get().uri("/api/v1/clients?search=robert.lim@")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(resultEmail).hasStatus(HttpStatus.OK);
        assertThat(resultEmail).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(resultEmail).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(client2.toString());

        // Search by phone digits
        var resultPhone = mvc.get().uri("/api/v1/clients?search=81234567")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(resultPhone).hasStatus(HttpStatus.OK);
        assertThat(resultPhone).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(resultPhone).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(client1.toString());

        // No matches returns empty items
        var resultNone = mvc.get().uri("/api/v1/clients?search=nonexistent")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(resultNone).hasStatus(HttpStatus.OK);
        assertThat(resultNone).bodyJson().extractingPath("$.items").asArray().isEmpty();
        assertThat(resultNone).bodyJson().extractingPath("$.page.totalElements").asNumber().isEqualTo(0);
        assertThat(resultNone).bodyJson().extractingPath("$.page.totalPages").asNumber().isEqualTo(0);
    }

    @Test
    void stablePaginationAndMetadataAcrossMultiplePages() {
        String[] ordinals = {"One", "Two", "Three", "Four", "Five"};
        for (int i = 1; i <= 5; i++) {
            UUID id = UUID.randomUUID();
            Instant created = Instant.parse(String.format("2026-09-18T10:0%d:00Z", i));
            persistClient(id, "Client" + ordinals[i - 1], "Test", "client" + i + "@example.com", "+658100000" + i, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, created);
        }

        // Page 0, size 2 (expect newest first: ClientFive, ClientFour)
        var page0 = mvc.get().uri("/api/v1/clients?page=0&size=2")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(page0).hasStatus(HttpStatus.OK);
        assertThat(page0).bodyJson().extractingPath("$.items").asArray().hasSize(2);
        assertThat(page0).bodyJson().extractingPath("$.items[0].firstName").asString().isEqualTo("ClientFive");
        assertThat(page0).bodyJson().extractingPath("$.items[1].firstName").asString().isEqualTo("ClientFour");
        assertThat(page0).bodyJson().extractingPath("$.page.page").asNumber().isEqualTo(0);
        assertThat(page0).bodyJson().extractingPath("$.page.size").asNumber().isEqualTo(2);
        assertThat(page0).bodyJson().extractingPath("$.page.totalElements").asNumber().isEqualTo(5);
        assertThat(page0).bodyJson().extractingPath("$.page.totalPages").asNumber().isEqualTo(3);
        assertThat(page0).bodyJson().extractingPath("$.page.hasNext").asBoolean().isTrue();
        assertThat(page0).bodyJson().extractingPath("$.page.hasPrevious").asBoolean().isFalse();

        // Page 1, size 2 (ClientThree, ClientTwo)
        var page1 = mvc.get().uri("/api/v1/clients?page=1&size=2")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(page1).hasStatus(HttpStatus.OK);
        assertThat(page1).bodyJson().extractingPath("$.items").asArray().hasSize(2);
        assertThat(page1).bodyJson().extractingPath("$.items[0].firstName").asString().isEqualTo("ClientThree");
        assertThat(page1).bodyJson().extractingPath("$.items[1].firstName").asString().isEqualTo("ClientTwo");
        assertThat(page1).bodyJson().extractingPath("$.page.hasNext").asBoolean().isTrue();
        assertThat(page1).bodyJson().extractingPath("$.page.hasPrevious").asBoolean().isTrue();

        // Page 2, size 2 (ClientOne)
        var page2 = mvc.get().uri("/api/v1/clients?page=2&size=2")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(page2).hasStatus(HttpStatus.OK);
        assertThat(page2).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(page2).bodyJson().extractingPath("$.items[0].firstName").asString().isEqualTo("ClientOne");
        assertThat(page2).bodyJson().extractingPath("$.page.hasNext").asBoolean().isFalse();
        assertThat(page2).bodyJson().extractingPath("$.page.hasPrevious").asBoolean().isTrue();
    }

    @Test
    void abusivePageAndSearchInputsReturnBadRequestProblem() {
        // negative page
        var negPage = mvc.get().uri("/api/v1/clients?page=-1")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(negPage).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(negPage).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");

        // zero size
        var zeroSize = mvc.get().uri("/api/v1/clients?size=0")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(zeroSize).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(zeroSize).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");

        // size > 100
        var overSize = mvc.get().uri("/api/v1/clients?size=101")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(overSize).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(overSize).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");

        // overlong search
        var overSearch = mvc.get().uri("/api/v1/clients?search=" + "a".repeat(101))
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(overSearch).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(overSearch).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");

        // deleted lifecycle not allowed in query
        var delLifecycle = mvc.get().uri("/api/v1/clients?lifecycle=DELETED")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();
        assertThat(delLifecycle).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(delLifecycle).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"ADMIN", "ROOT_ADMIN"})
    void administratorListsAcrossOwnersWithinEntityExcludingDeleted(UserRole role) {
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true,
            AGENT_USER_ID,
            role,
            UserAccountStatus.ACTIVE,
            null,
            Instant.parse("2026-09-18T06:00:00Z")
        ));

        UUID active = UUID.randomUUID();
        UUID inactive = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-09-18T10:00:00Z");
        persistClient(active, "Alice", "Wong", "alice@example.com", "+6581111111", AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, createdAt);
        persistClient(inactive, "Bob", "Lee", "bob@example.com", "+6582222222", OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, createdAt.minusSeconds(1));
        persistClient(UUID.randomUUID(), "Charlie", "Deleted", "charlie@example.com", "+6583333333", OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.DELETED, createdAt);
        persistClient(UUID.randomUUID(), "Eve", "OtherEntity", "eve@example.com", "+6584444444", AGENT_USER_ID.toString(), OTHER_ENTITY_ID, ClientLifecycle.ACTIVE, createdAt);

        var result = mvc.get().uri("/api/v1/clients")
            .with(agentAuth("admin-user", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.items").asArray().hasSize(2);
        assertThat(result).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(active.toString());
        assertThat(result).bodyJson().extractingPath("$.items[1].clientId").asString().isEqualTo(inactive.toString());
        assertThat(result).bodyJson().extractingPath("$.page.totalElements").asNumber().isEqualTo(2);
    }

    private void persistClient(
        UUID clientId,
        String firstName,
        String lastName,
        String email,
        String phone,
        String owningAgentId,
        String legalEntityId,
        ClientLifecycle lifecycle,
        Instant createdAt
    ) {
        ClientProfile profile = new ClientProfile(
            new PersonName(firstName),
            new PersonName(lastName),
            LocalDate.of(1990, 1, 15),
            Gender.FEMALE,
            new EmailAddress(email),
            new PhoneNumber(phone),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
        Client client = Client.create(new ClientId(clientId), legalEntityId, owningAgentId, profile, createdAt);
        clients.saveAndFlush(client);

        if (lifecycle == ClientLifecycle.DELETED) {
            jdbc.update("UPDATE client SET lifecycle = 'DELETED', deleted_at = NOW() WHERE client_id = ?", clientId);
        } else if (lifecycle == ClientLifecycle.ACTIVE) {
            jdbc.update("UPDATE client SET lifecycle = 'ACTIVE', verification_status = 'APPROVED', verified_by = ?, verified_at = NOW(), verified_profile_version = 0 WHERE client_id = ?", owningAgentId, clientId);
        }
    }

    private RequestPostProcessor agentAuth(String subject, String scope) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity(
                subject,
                "refresh-family-123",
                Instant.parse("2026-09-18T06:00:00Z"),
                "test-frontend-client",
                Set.of(scope)
            ),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_" + scope))
        ));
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

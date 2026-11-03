package com.scrooge.crm.clientmanagement.integration;

import com.scrooge.crm.clientmanagement.support.TestClients;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class ClientNoteIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final UUID OTHER_AGENT_USER_ID = UUID.fromString("9e7759cc-9b26-5c55-ab93-db6e9e45cfc2");
    private static final UUID ADMIN_USER_ID = UUID.fromString("1a2b3c4d-1111-4222-8333-944455556666");
    private static final String READ = "client-management/clients.read";
    private static final String WRITE = "client-management/clients.write";

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    private final MockMvcTester mvc;
    private final ClientRepository clients;
    private final JdbcTemplate jdbc;

    @Autowired
    ClientNoteIT(MockMvcTester mvc, ClientRepository clients, JdbcTemplate jdbc) {
        this.mvc = mvc;
        this.clients = clients;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void cleanAndSignInAsAgent() {
        jdbc.update("DELETE FROM client_reminder_state");
        jdbc.update("DELETE FROM client_note");
        jdbc.update("DELETE FROM audit_outbox");
        jdbc.execute("ALTER TABLE audit_event DISABLE TRIGGER audit_event_append_only");
        try {
            jdbc.execute("TRUNCATE TABLE audit_event CASCADE");
        } finally {
            jdbc.execute("ALTER TABLE audit_event ENABLE TRIGGER audit_event_append_only");
        }
        clients.deleteAll();
        signInAs(AGENT_USER_ID, UserRole.AGENT);
    }

    @Test
    void owningAgentAddsNotesAndPinnedFactsThatListPinnedFirstWithEncryptedAudit() {
        UUID clientId = persistClient(AGENT_USER_ID);

        var note = add(clientId, "{\"body\":\"  Planning a family trip to Japan in December.\\nAsked about fees.  \",\"kind\":\"PERSONAL\"}");
        assertThat(note).hasStatus(HttpStatus.CREATED);
        assertThat(note).bodyJson().extractingPath("$.body").asString()
            .isEqualTo("Planning a family trip to Japan in December.\nAsked about fees.");
        assertThat(note).bodyJson().extractingPath("$.kind").asString().isEqualTo("PERSONAL");
        assertThat(note).bodyJson().extractingPath("$.pinned").isEqualTo(false);
        assertThat(note).bodyJson().extractingPath("$.authorId").asString().isEqualTo(AGENT_USER_ID.toString());
        assertThat(add(clientId, "{\"body\":\"Prefers calls after 6pm\",\"pinned\":true}")).hasStatus(HttpStatus.CREATED);

        var list = mvc.get().uri("/api/v1/clients/" + clientId + "/notes").with(token(READ)).exchange();
        assertThat(list).hasStatusOk();
        assertThat(list).bodyJson().extractingPath("$.items[*].body").asArray()
            .containsExactly("Prefers calls after 6pm", "Planning a family trip to Japan in December.\nAsked about fees.");

        assertThat(jdbc.queryForList("SELECT action FROM audit_event", String.class))
            .containsExactly("NOTE_ADDED", "NOTE_ADDED");
        assertThat(count("audit_outbox")).isEqualTo(2);
        for (byte[] ciphertext : jdbc.queryForList("SELECT encrypted_change_data FROM audit_event", byte[].class)) {
            assertThat(new String(ciphertext, StandardCharsets.ISO_8859_1)).doesNotContain("Japan").doesNotContain("6pm");
        }
    }

    @Test
    void pinnedFactsAreShortAndLimitedToEight() {
        UUID clientId = persistClient(AGENT_USER_ID);

        var tooLong = add(clientId, "{\"body\":\"" + "x".repeat(161) + "\",\"pinned\":true}");
        assertThat(tooLong).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(tooLong).bodyJson().extractingPath("$.errors[0].field").asString().isEqualTo("body");
        assertThat(add(clientId, "{\"body\":\"   \"}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(add(clientId, "{\"body\":\"x\",\"kind\":\"GOSSIP\"}")).hasStatus(HttpStatus.BAD_REQUEST);

        for (int i = 1; i <= 8; i++) {
            assertThat(add(clientId, "{\"body\":\"Fact " + i + "\",\"pinned\":true}")).hasStatus(HttpStatus.CREATED);
        }
        var ninth = add(clientId, "{\"body\":\"Fact 9\",\"pinned\":true}");
        assertThat(ninth).hasStatus(HttpStatus.CONFLICT);
        assertThat(ninth).bodyJson().extractingPath("$.detail").asString().contains("at most 8 pinned facts");
        assertThat(add(clientId, "{\"body\":\"An ordinary note still fits\"}")).hasStatus(HttpStatus.CREATED);
        assertThat(count("client_note")).isEqualTo(9);
    }

    @Test
    void editingPinsAndRewordsWithOptimisticVersionAndAuditsOnlyRealChanges() {
        UUID clientId = persistClient(AGENT_USER_ID);
        String noteId = add(clientId, "{\"body\":\"Not keen on investment products\",\"kind\":\"PREFERENCE\"}")
            .getResponse().getHeader("Location").replaceAll(".*/", "");

        var stale = patch(clientId, noteId, "{\"pinned\":true,\"recordVersion\":7}");
        assertThat(stale).hasStatus(HttpStatus.CONFLICT);
        assertThat(stale).bodyJson().extractingPath("$.code").asString().isEqualTo("stale-version");

        var pinned = patch(clientId, noteId, "{\"body\":\"Prefers fixed deposits\",\"pinned\":true,\"recordVersion\":0}");
        assertThat(pinned).hasStatusOk();
        assertThat(pinned).bodyJson().extractingPath("$.body").asString().isEqualTo("Prefers fixed deposits");
        assertThat(pinned).bodyJson().extractingPath("$.pinned").isEqualTo(true);
        assertThat(pinned).bodyJson().extractingPath("$.kind").asString().isEqualTo("PREFERENCE");
        assertThat(pinned).bodyJson().extractingPath("$.recordVersion").isEqualTo(1);

        assertThat(patch(clientId, noteId, "{\"pinned\":true,\"recordVersion\":1}")).hasStatusOk();
        assertThat(jdbc.queryForList("SELECT action FROM audit_event ORDER BY occurred_at", String.class))
            .containsExactly("NOTE_ADDED", "NOTE_UPDATED");
    }

    @Test
    void deletedNotesLeaveTheListAndCannotBeEdited() {
        UUID clientId = persistClient(AGENT_USER_ID);
        String noteId = add(clientId, "{\"body\":\"Old phone number noted\"}")
            .getResponse().getHeader("Location").replaceAll(".*/", "");

        var deleted = mvc.delete().uri("/api/v1/clients/" + clientId + "/notes/" + noteId).with(token(WRITE)).exchange();
        assertThat(deleted).hasStatus(HttpStatus.NO_CONTENT);
        var list = mvc.get().uri("/api/v1/clients/" + clientId + "/notes").with(token(READ)).exchange();
        assertThat(list).bodyJson().extractingPath("$.items").asArray().isEmpty();
        assertThat(patch(clientId, noteId, "{\"body\":\"again\",\"recordVersion\":1}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(jdbc.queryForList("SELECT action FROM audit_event ORDER BY occurred_at", String.class))
            .containsExactly("NOTE_ADDED", "NOTE_DELETED");
    }

    @Test
    void anAdminReadsButCannotWriteAndAnotherAgentCannotSeeTheNotes() {
        UUID clientId = persistClient(AGENT_USER_ID);
        assertThat(add(clientId, "{\"body\":\"Two kids\",\"pinned\":true}")).hasStatus(HttpStatus.CREATED);

        signInAs(ADMIN_USER_ID, UserRole.ADMIN);
        var adminList = mvc.get().uri("/api/v1/clients/" + clientId + "/notes").with(token(READ)).exchange();
        assertThat(adminList).hasStatusOk();
        assertThat(adminList).bodyJson().extractingPath("$.items[0].body").asString().isEqualTo("Two kids");
        assertThat(add(clientId, "{\"body\":\"Admin note\"}")).hasStatus(HttpStatus.FORBIDDEN);

        signInAs(OTHER_AGENT_USER_ID, UserRole.AGENT);
        assertThat(mvc.get().uri("/api/v1/clients/" + clientId + "/notes").with(token(READ)).exchange())
            .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(add(clientId, "{\"body\":\"Not my client\"}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(count("client_note")).isEqualTo(1);
    }

    private MvcTestResult add(UUID clientId, String json) {
        return mvc.post().uri("/api/v1/clients/" + clientId + "/notes")
            .contentType(MediaType.APPLICATION_JSON).content(json).with(token(WRITE)).exchange();
    }

    private MvcTestResult patch(UUID clientId, String noteId, String json) {
        return mvc.patch().uri("/api/v1/clients/" + clientId + "/notes/" + noteId)
            .contentType(MediaType.APPLICATION_JSON).content(json).with(token(WRITE)).exchange();
    }

    private void signInAs(UUID userId, UserRole role) {
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, userId, role, UserAccountStatus.ACTIVE, null, Instant.parse("2026-10-31T06:00:00Z")));
    }

    private UUID persistClient(UUID owningAgentId) {
        UUID clientId = UUID.randomUUID();
        ClientProfile profile = new ClientProfile(
            new PersonName("Mei Ling"),
            new PersonName("Lim"),
            LocalDate.of(1988, 11, 5),
            Gender.FEMALE,
            new EmailAddress("mei.ling@example.com"),
            new PhoneNumber("+6581234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
        clients.saveAndFlush(TestClients.create(new ClientId(clientId), LEGAL_ENTITY_ID, owningAgentId.toString(), profile,
            Instant.parse("2026-10-01T02:00:00Z")));
        return clientId;
    }

    private static RequestPostProcessor token(String scope) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity("subject", "jti-subject", Instant.parse("2026-10-31T06:00:00Z"),
                "test-frontend-client", Set.of(scope)),
            null,
            List.of(new SimpleGrantedAuthority("SCOPE_" + scope))
        ));
    }

    private long count(String table) {
        Long value = jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return value == null ? 0 : value;
    }
}

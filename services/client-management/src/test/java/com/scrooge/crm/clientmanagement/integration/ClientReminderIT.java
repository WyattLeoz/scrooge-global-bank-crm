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
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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
class ClientReminderIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final UUID OTHER_AGENT_USER_ID = UUID.fromString("9e7759cc-9b26-5c55-ab93-db6e9e45cfc2");
    private static final UUID ADMIN_USER_ID = UUID.fromString("1a2b3c4d-1111-4222-8333-944455556666");
    private static final String READ = "client-management/clients.read";
    private static final String WRITE = "client-management/clients.write";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Singapore"));

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    private final MockMvcTester mvc;
    private final ClientRepository clients;
    private final JdbcTemplate jdbc;

    @Autowired
    ClientReminderIT(MockMvcTester mvc, ClientRepository clients, JdbcTemplate jdbc) {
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
    void aNoteCarriesARemindMeDateThatCanBeChangedOrRemovedAndIsAudited() {
        UUID clientId = persistClient(AGENT_USER_ID, "mei.ling@example.com", "+6581234567");
        var added = add(clientId, "{\"body\":\"Japan trip in December\",\"remindOn\":\"" + TODAY.plusDays(5) + "\"}");
        assertThat(added).hasStatus(HttpStatus.CREATED);
        assertThat(added).bodyJson().extractingPath("$.remindOn").asString().isEqualTo(TODAY.plusDays(5).toString());
        String noteId = added.getResponse().getHeader("Location").replaceAll(".*/", "");

        var moved = patch(clientId, noteId, "{\"remindOn\":\"" + TODAY.plusDays(9) + "\",\"recordVersion\":0}");
        assertThat(moved).hasStatusOk();
        assertThat(moved).bodyJson().extractingPath("$.remindOn").asString().isEqualTo(TODAY.plusDays(9).toString());
        var cleared = patch(clientId, noteId, "{\"clearRemindOn\":true,\"recordVersion\":1}");
        assertThat(cleared).hasStatusOk();
        assertThat(cleared).bodyJson().extractingPath("$.remindOn").isNull();
        assertThat(jdbc.queryForList("SELECT action FROM audit_event ORDER BY occurred_at", String.class))
            .containsExactly("NOTE_ADDED", "NOTE_UPDATED", "NOTE_UPDATED");
    }

    @Test
    void theAgentSeesNoteRemindersInTheRangeForTheirOwnClientsOnly() {
        UUID mine = persistClient(AGENT_USER_ID, "mei.ling@example.com", "+6581234567");
        UUID theirs = persistClient(OTHER_AGENT_USER_ID, "wei.ming@example.com", "+6581234568");
        add(mine, "{\"body\":\"Send the rates\",\"remindOn\":\"" + TODAY.plusDays(2) + "\"}");
        add(mine, "{\"body\":\"Far away\",\"remindOn\":\"" + TODAY.plusDays(60) + "\"}");
        add(mine, "{\"body\":\"No date\"}");
        String gone = add(mine, "{\"body\":\"Deleted\",\"remindOn\":\"" + TODAY.plusDays(1) + "\"}")
            .getResponse().getHeader("Location").replaceAll(".*/", "");
        assertThat(mvc.delete().uri("/api/v1/clients/" + mine + "/notes/" + gone).with(token(WRITE)).exchange())
            .hasStatus(HttpStatus.NO_CONTENT);
        signInAs(OTHER_AGENT_USER_ID, UserRole.AGENT);
        add(theirs, "{\"body\":\"Not mine\",\"remindOn\":\"" + TODAY.plusDays(2) + "\"}");
        signInAs(AGENT_USER_ID, UserRole.AGENT);

        var list = list(TODAY.minusDays(7), TODAY.plusDays(14));
        assertThat(list).hasStatusOk();
        assertThat(list).bodyJson().extractingPath("$.notes[*].body").asArray().containsExactly("Send the rates");
        assertThat(list).bodyJson().extractingPath("$.notes[0].clientName").asString().isEqualTo("Mei Ling Lim");
        assertThat(list).bodyJson().extractingPath("$.notes[0].remindOn").asString().isEqualTo(TODAY.plusDays(2).toString());
        assertThat(list(TODAY, TODAY.plusDays(401))).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(list(TODAY, TODAY.minusDays(1))).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void remindersAreMarkedDoneSnoozedOrOpenedAgainAndEachChangeIsAudited() {
        UUID clientId = persistClient(AGENT_USER_ID, "mei.ling@example.com", "+6581234567");
        String birthday = "BIRTHDAY:" + TODAY.plusDays(3);

        var done = put(clientId, birthday, "{\"status\":\"DONE\"}");
        assertThat(done).hasStatusOk();
        // Asking for the state it already has changes nothing, so nothing more is audited.
        assertThat(put(clientId, birthday, "{\"status\":\"DONE\"}")).hasStatusOk();
        assertThat(done).bodyJson().extractingPath("$.status").asString().isEqualTo("DONE");
        assertThat(list(TODAY, TODAY.plusDays(7))).bodyJson().extractingPath("$.states[*].key").asArray().containsExactly(birthday);

        assertThat(put(clientId, birthday, "{\"status\":\"SNOOZED\",\"snoozedUntil\":\"" + TODAY + "\"}"))
            .hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(put(clientId, birthday, "{\"status\":\"SNOOZED\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        var snoozed = put(clientId, birthday, "{\"status\":\"SNOOZED\",\"snoozedUntil\":\"" + TODAY.plusDays(7) + "\"}");
        assertThat(snoozed).hasStatusOk();
        assertThat(snoozed).bodyJson().extractingPath("$.snoozedUntil").asString().isEqualTo(TODAY.plusDays(7).toString());

        assertThat(put(clientId, birthday, "{\"status\":\"OPEN\"}")).hasStatusOk();
        assertThat(list(TODAY, TODAY.plusDays(7))).bodyJson().extractingPath("$.states").asArray().isEmpty();
        assertThat(put(clientId, "birthday;drop", "{\"status\":\"DONE\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        // Opening a reminder with no state changes nothing either.
        assertThat(put(clientId, birthday, "{\"status\":\"OPEN\"}")).hasStatusOk();
        assertThat(jdbc.queryForList("SELECT action FROM audit_event ORDER BY occurred_at", String.class))
            .containsExactly("REMINDER_COMPLETED", "REMINDER_SNOOZED", "REMINDER_REOPENED");
        assertThat(jdbc.queryForList("SELECT DISTINCT client_id::text || '/' || actor_id FROM audit_event", String.class))
            .containsExactly(clientId + "/" + AGENT_USER_ID);
        assertThat(count("audit_outbox")).isEqualTo(3);
    }

    @Test
    void aNewRemindMeDateOpensANoteReminderMarkedDoneAgain() {
        UUID clientId = persistClient(AGENT_USER_ID, "mei.ling@example.com", "+6581234567");
        String noteId = add(clientId, "{\"body\":\"Send the rates\",\"remindOn\":\"" + TODAY + "\"}")
            .getResponse().getHeader("Location").replaceAll(".*/", "");
        String key = "NOTE:" + noteId;
        assertThat(put(clientId, key, "{\"status\":\"DONE\"}")).hasStatusOk();

        // Changing only the text leaves the reminder done.
        assertThat(patch(clientId, noteId, "{\"body\":\"Send the new rates\",\"recordVersion\":0}")).hasStatusOk();
        assertThat(list(TODAY, TODAY.plusDays(7))).bodyJson().extractingPath("$.states[*].key").asArray().containsExactly(key);

        assertThat(patch(clientId, noteId, "{\"remindOn\":\"" + TODAY.plusDays(3) + "\",\"recordVersion\":1}")).hasStatusOk();
        assertThat(list(TODAY, TODAY.plusDays(7))).bodyJson().extractingPath("$.states").asArray().isEmpty();
        assertThat(jdbc.queryForList("SELECT action FROM audit_event ORDER BY occurred_at, action", String.class))
            .containsExactly("NOTE_ADDED", "REMINDER_COMPLETED", "NOTE_UPDATED", "NOTE_UPDATED", "REMINDER_REOPENED");
    }

    @Test
    void onlyTheOwningAgentWorksWithReminders() {
        UUID clientId = persistClient(AGENT_USER_ID, "mei.ling@example.com", "+6581234567");
        String key = "ANNIVERSARY:" + TODAY.plusDays(4);

        signInAs(ADMIN_USER_ID, UserRole.ADMIN);
        assertThat(list(TODAY, TODAY.plusDays(7))).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(put(clientId, key, "{\"status\":\"DONE\"}")).hasStatus(HttpStatus.FORBIDDEN);

        signInAs(OTHER_AGENT_USER_ID, UserRole.AGENT);
        assertThat(put(clientId, key, "{\"status\":\"DONE\"}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(count("client_reminder_state")).isZero();
    }

    private MvcTestResult add(UUID clientId, String json) {
        return mvc.post().uri("/api/v1/clients/" + clientId + "/notes")
            .contentType(MediaType.APPLICATION_JSON).content(json).with(token(WRITE)).exchange();
    }

    private MvcTestResult patch(UUID clientId, String noteId, String json) {
        return mvc.patch().uri("/api/v1/clients/" + clientId + "/notes/" + noteId)
            .contentType(MediaType.APPLICATION_JSON).content(json).with(token(WRITE)).exchange();
    }

    private MvcTestResult put(UUID clientId, String key, String json) {
        return mvc.put().uri("/api/v1/clients/" + clientId + "/reminders/" + key)
            .contentType(MediaType.APPLICATION_JSON).content(json).with(token(WRITE)).exchange();
    }

    private MvcTestResult list(LocalDate from, LocalDate to) {
        return mvc.get().uri("/api/v1/clients/reminders?from=" + from + "&to=" + to).with(token(READ)).exchange();
    }

    private void signInAs(UUID userId, UserRole role) {
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, userId, role, UserAccountStatus.ACTIVE, null, Instant.parse("2026-10-31T06:00:00Z")));
    }

    private UUID persistClient(UUID owningAgentId, String email, String phone) {
        UUID clientId = UUID.randomUUID();
        ClientProfile profile = new ClientProfile(
            new PersonName("Mei Ling"),
            new PersonName("Lim"),
            LocalDate.of(1988, 11, 5),
            Gender.FEMALE,
            new EmailAddress(email),
            new PhoneNumber(phone),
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

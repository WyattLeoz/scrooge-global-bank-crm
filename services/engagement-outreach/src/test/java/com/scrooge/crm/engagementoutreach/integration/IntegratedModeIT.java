package com.scrooge.crm.engagementoutreach.integration;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.NADIA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.Postgres17;
import com.scrooge.crm.engagementoutreach.support.StubServer;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Integrated mode end to end against stub User Management and Client Management: every request
 * is authorized by User Management, and every client's rows need Client Management's decision.
 * When either cannot answer, the service fails closed with a 503. No client facts are copied:
 * the client exists only in Client Management.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.mode=integrated")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class IntegratedModeIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final StubServer STUB = startStub();

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;

    private final UUID client = UUID.randomUUID();

    private static StubServer startStub() {
        try {
            return new StubServer();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void integration(DynamicPropertyRegistry registry) {
        IntegrationFixtures.register(registry, STUB);
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @BeforeEach
    void dependencies() {
        IntegrationFixtures.grantsAgents(STUB);
        IntegrationFixtures.allowsEverything(STUB);
    }

    private MvcTestResult logVisit() {
        return mvc.post().uri("/api/v1/outreach/clients/{id}/attempts", client)
                .header("Authorization", bearer(MAYA))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"direction":"INBOUND","channel":"BRANCH","purpose":"SERVICE","outcome":"CONNECTED"}""")
                .exchange();
    }

    private int attempts() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM contact_attempt WHERE client_id = ?", Integer.class, client);
    }

    @Test
    void aGrantFromUserManagementLetsTheAgentIn() {
        assertThat(mvc.get().uri("/api/v1/outreach/me").header("Authorization", bearer(MAYA)))
                .hasStatusOk()
                .bodyJson().extractingPath("$.role").isEqualTo("AGENT");
    }

    @Test
    void onlyAgentsWorkTheQueueAndLogAttempts() {
        STUB.answer(IntegrationFixtures.CHECKS, 200, """
                {"granted":true,"userId":"%s","role":"ADMIN","accountStatus":"ACTIVE","denialReason":null,
                 "checkedAt":"2026-10-13T02:00:00Z"}""".formatted(NADIA));
        String admin = bearer(NADIA);

        assertThat(mvc.get().uri("/api/v1/outreach/me").header("Authorization", admin)).hasStatusOk();
        assertThat(mvc.get().uri("/api/v1/outreach/queue").header("Authorization", admin)).hasStatus(403);
        assertThat(mvc.get().uri("/api/v1/outreach/me/summary").header("Authorization", admin)).hasStatus(403);
        assertThat(mvc.get().uri("/api/v1/outreach/clients/{id}/attempts", client).header("Authorization", admin))
                .hasStatus(403);
    }

    @Test
    void userManagementDownMeansServiceUnavailableAndNoClientManagementCall() {
        STUB.answer(IntegrationFixtures.CHECKS, 500, "{}");
        int asked = STUB.hits(IntegrationFixtures.DECISIONS);

        MvcTestResult result = mvc.get().uri("/api/v1/outreach/clients/{id}/attempts", client)
                .header("Authorization", bearer(MAYA)).exchange();

        assertThat(result).hasStatus(503).hasHeader("Retry-After", "5");
        assertThat(result).bodyText().contains("dependency-unavailable");
        assertThat(STUB.hits(IntegrationFixtures.DECISIONS)).isEqualTo(asked);
    }

    @Test
    void clientManagementAllowingTheWriteRecordsTheAttempt() {
        assertThat(logVisit()).hasStatus(201);
        assertThat(attempts()).isEqualTo(1);
    }

    @Test
    void clientManagementDenyingTheWriteLooksLikeAnUnknownClient() {
        IntegrationFixtures.decides(STUB, asked -> false);

        assertThat(logVisit()).hasStatus(404);
        assertThat(attempts()).isZero();
    }

    @Test
    void clientManagementTimingOutRefusesTheWrite() {
        STUB.answer(IntegrationFixtures.DECISIONS, 200, "{}", Duration.ofMillis(1500));

        MvcTestResult result = logVisit();

        assertThat(result).hasStatus(503).hasHeader("Retry-After", "5");
        assertThat(attempts()).isZero();
    }

    @Test
    void anAllowanceForAnotherActionNeverGrantsTheWrite() {
        STUB.answer(IntegrationFixtures.DECISIONS, 200, """
                {"allowed":true,"clientId":"%s","legalEntityId":"sg","action":"READ_OUTREACH_HISTORY","reason":null,
                 "checkedAt":"2026-10-13T02:00:00Z"}""".formatted(client));

        assertThat(logVisit()).hasStatus(404);
        assertThat(attempts()).isZero();
    }
}

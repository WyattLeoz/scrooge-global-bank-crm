package com.scrooge.crm.engagementoutreach.integration;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.Postgres17;
import com.scrooge.crm.engagementoutreach.support.StubServer;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A client's attempt history. Client Management decides READ_OUTREACH_HISTORY before any row is
 * read: a denial looks like an unknown client, and no answer fails closed.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.mode=integrated")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class ClientHistoryIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final StubServer STUB = startStub();
    private static final Instant T0 = Instant.parse("2026-10-20T02:00:00Z");

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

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

    /** An attempt {@code hours} after T0, recorded {@code lateBy} after it happened. */
    private UUID attempt(String entity, String channel, String outcome, int hours, Duration lateBy) {
        UUID attemptId = UUID.randomUUID();
        Instant occurredAt = T0.plus(Duration.ofHours(hours));
        jdbc.update("""
                INSERT INTO contact_attempt (attempt_id, client_id, legal_entity_id, agent_id, direction, channel, purpose,
                    outcome, notes, occurred_at, recorded_at, recorded_by, rule_override_codes, idempotency_key, source)
                VALUES (?, ?, ?, ?, 'OUTBOUND', ?, 'RELATIONSHIP', ?, 'Spoke about statements', ?, ?, ?,
                    '{DAILY_LIMIT}', ?, 'AGENT')""",
                attemptId, client, entity, MAYA, channel, outcome, Timestamp.from(occurredAt),
                Timestamp.from(occurredAt.plus(lateBy)), MAYA, UUID.randomUUID().toString());
        return attemptId;
    }

    private UUID attempt(String outcome, int hours) {
        return attempt("sg", "PHONE", outcome, hours, Duration.ZERO);
    }

    private MvcTestResult history(String query) {
        return mvc.get().uri("/api/v1/outreach/clients/" + client + "/attempts" + query)
                .header("Authorization", bearer(MAYA)).exchange();
    }

    private JsonNode page(String query) throws Exception {
        MvcTestResult result = history(query);
        assertThat(result).hasStatusOk().hasHeader("Cache-Control", "no-store");
        return json.readTree(result.getResponse().getContentAsString());
    }

    private static List<String> ids(JsonNode page) {
        return page.get("items").values().stream().map(item -> item.get("attemptId").stringValue()).toList();
    }

    @Test
    void newestFirstInThisEntityIncludingThePreviousReleasesRows() throws Exception {
        UUID oldest = attempt("CONNECTED", 0);
        UUID previousRelease = attempt(null, "SMS", "NO_ANSWER", 24, Duration.ZERO);
        attempt("hk", "PHONE", "CONNECTED", 36, Duration.ZERO);
        UUID newest = attempt("sg", "EMAIL", "INTERESTED", 48, Duration.ofHours(3));

        JsonNode page = page("");

        assertThat(ids(page)).containsExactly(newest.toString(), previousRelease.toString(), oldest.toString());
        JsonNode first = page.get("items").get(0);
        assertThat(first.get("agentId").stringValue()).isEqualTo(MAYA);
        assertThat(first.get("notes").stringValue()).isEqualTo("Spoke about statements");
        assertThat(first.get("ruleOverrides").get(0).stringValue()).isEqualTo("DAILY_LIMIT");
        assertThat(first.get("backdated").booleanValue()).isTrue();
        assertThat(page.get("items").get(1).get("backdated").booleanValue()).isFalse();
        assertThat(page.get("page").get("totalElements").intValue()).isEqualTo(3);

        JsonNode asked = json.readTree(STUB.bodies(IntegrationFixtures.DECISIONS).getLast());
        assertThat(asked.get("action").stringValue()).isEqualTo("READ_OUTREACH_HISTORY");
        assertThat(asked.get("clientId").stringValue()).isEqualTo(client.toString());
        assertThat(asked.get("requestingActorId").stringValue()).isEqualTo(MAYA);
    }

    @Test
    void filtersAndPages() throws Exception {
        UUID a = attempt("NO_ANSWER", 0);
        UUID b = attempt("CONNECTED", 10);
        UUID c = attempt("sg", "SMS", "CONNECTED", 20, Duration.ZERO);
        UUID d = attempt("NO_ANSWER", 30);

        assertThat(ids(page("?outcome=NO_ANSWER"))).containsExactly(d.toString(), a.toString());
        assertThat(ids(page("?channel=SMS"))).containsExactly(c.toString());
        assertThat(ids(page("?from=" + T0.plus(Duration.ofHours(10)) + "&to=" + T0.plus(Duration.ofHours(30)))))
                .containsExactly(c.toString(), b.toString());

        JsonNode second = page("?page=1&size=3");
        assertThat(ids(second)).containsExactly(a.toString());
        assertThat(second.get("page").get("page").intValue()).isEqualTo(1);
        assertThat(second.get("page").get("totalPages").intValue()).isEqualTo(2);
        assertThat(second.get("page").get("hasNext").booleanValue()).isFalse();
        assertThat(second.get("page").get("hasPrevious").booleanValue()).isTrue();
    }

    @Test
    void aClientWithNoAttemptsHasAnEmptyHistory() throws Exception {
        assertThat(page("").get("items").size()).isZero();
    }

    @Test
    void aDenialLooksLikeAnUnknownClient() {
        attempt("CONNECTED", 0);
        IntegrationFixtures.decides(STUB, asked -> false);

        MvcTestResult denied = history("");

        assertThat(denied).hasStatus(404);
        assertThat(denied).bodyJson().extractingPath("$.code").isEqualTo("client-not-found");
        assertThat(denied).bodyText().doesNotContain("Spoke about statements");
    }

    @Test
    void noAnswerFromClientManagementFailsClosed() {
        attempt("CONNECTED", 0);
        STUB.answer(IntegrationFixtures.DECISIONS, 503, "{}");
        MvcTestResult unavailable = history("");
        assertThat(unavailable).hasStatus(503).hasHeader("Retry-After", "5");
        assertThat(unavailable).bodyJson().extractingPath("$.code").isEqualTo("dependency-unavailable");
        assertThat(unavailable).bodyText().doesNotContain("Spoke about statements");

        STUB.answer(IntegrationFixtures.DECISIONS, 200, "{}", Duration.ofMillis(1500));
        assertThat(history("")).hasStatus(503);
    }

    @Test
    void badParametersAreRefusedBeforeAsking() {
        int before = STUB.hits(IntegrationFixtures.DECISIONS);

        assertThat(history("?outcome=MAYBE")).hasStatus(400);
        assertThat(history("?size=101")).hasStatus(400);
        assertThat(history("?page=-1")).hasStatus(400);
        assertThat(STUB.hits(IntegrationFixtures.DECISIONS)).isEqualTo(before);
    }
}

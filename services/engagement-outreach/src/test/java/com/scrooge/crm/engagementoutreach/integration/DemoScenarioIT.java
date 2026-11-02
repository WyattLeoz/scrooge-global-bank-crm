package com.scrooge.crm.engagementoutreach.integration;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.BEN;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.DORA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.NADIA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.OpenApiSchemaChecker;
import com.scrooge.crm.engagementoutreach.support.OutreachContract;
import com.scrooge.crm.engagementoutreach.support.Postgres17;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Demo mode on the seed, as the frontend drives it: Maya's queue and home page, a client's
 * history, and the logging moments, through the HTTP API only. The seed's owners stand in for
 * Client Management. Every response is checked against the published OpenAPI contract.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.demo.seed-on-startup=true")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class DemoScenarioIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final String OVERDUE = story(1);
    private static final String DUE_TODAY_MORNING = story(2);
    private static final String DUE_TODAY_AFTERNOON = story(3);
    private static final String DUE_IN_THREE_DAYS = story(4);
    private static final String NOT_INTERESTED = story(5);
    private static final String ROLLING_LIMIT = story(6);
    private static final String CLOSED = story(7);
    private static final String BENS = story(17);
    private static final String JSON = "application/json";
    private static final String PROBLEM = "application/problem+json";

    private static OpenApiSchemaChecker contract;

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    private static String story(int n) {
        return "5e1e0000-0000-4000-8000-%012d".formatted(n);
    }

    @BeforeAll
    static void readContract() throws Exception {
        contract = new OpenApiSchemaChecker(OutreachContract.load());
    }

    @Test
    void theDemo() throws Exception {
        assertThat(get(MAYA, "/me", "/me").get("role").stringValue()).isEqualTo("AGENT");

        // 1. Today: the overdue callback first, then the two due later today; nothing from Ben.
        List<String> today = clients(get(MAYA, "/queue", "/queue"));
        assertThat(today).containsExactly(OVERDUE, DUE_TODAY_MORNING, DUE_TODAY_AFTERNOON);
        assertThat(get(MAYA, "/queue", "/queue").get("items").get(0).get("overdue").booleanValue()).isTrue();
        assertThat(clients(get(MAYA, "/queue?limit=100&until=" + followUpsEnd(), "/queue")))
                .containsExactly(OVERDUE, DUE_TODAY_MORNING, DUE_TODAY_AFTERNOON, DUE_IN_THREE_DAYS);
        assertThat(clients(get(BEN, "/queue?limit=200", "/queue"))).containsExactly(BENS);
        JsonNode summary = get(MAYA, "/me/summary", "/me/summary");
        assertThat(summary.get("totals").get("callbacksDueToday").intValue()).isEqualTo(3);

        // 2. A client's history, newest first.
        JsonNode history = get(MAYA, "/clients/" + NOT_INTERESTED + "/attempts", "/clients/{clientId}/attempts");
        assertThat(history.get("items").get(0).get("outcome").stringValue()).isEqualTo("NOT_INTERESTED");
        assertThat(history.get("page").get("totalElements").intValue()).isGreaterThan(1);

        // 3. The follow-up call on the overdue callback completes it and takes it off the queue.
        JsonNode called = log(OVERDUE, "CONNECTED", "", 201);
        assertThat(called.get("effects").get("resolvedCallbackId").stringValue()).isNotBlank();
        assertThat(clients(get(MAYA, "/queue", "/queue"))).doesNotContain(OVERDUE);

        // 4. Rules: a cooldown and a rolling limit need an acknowledgement; a closed client is a hard block.
        assertThat(log(NOT_INTERESTED, "CONNECTED", "", 409).get("violations").get(0).get("code").stringValue())
                .isEqualTo("COOLDOWN");
        assertThat(log(NOT_INTERESTED, "CONNECTED", ",\"acknowledgedViolations\":[\"COOLDOWN\"]", 201)
                .get("attempt").get("ruleOverrides").get(0).stringValue()).isEqualTo("COOLDOWN");
        assertThat(log(ROLLING_LIMIT, "CONNECTED", "", 409).get("violations").get(0).get("code").stringValue())
                .isEqualTo("ROLLING_LIMIT");
        assertThat(log(CLOSED, "CONNECTED", ",\"acknowledgedViolations\":[\"CLOSED\"]", 422).get("code").stringValue())
                .isEqualTo("contact-hard-block");

        // 5. A callback request books a callback that shows on the Follow-ups list.
        String due = LocalDate.now(ZoneId.of("Asia/Singapore")).plusDays(2) + "T07:00:00Z";
        JsonNode booked = log(story(12), "CALLBACK_REQUESTED", ",\"callbackAt\":\"" + due + "\"", 201);
        assertThat(booked.get("effects").get("callback").get("dueAt").stringValue()).isEqualTo(due);
        assertThat(clients(get(MAYA, "/queue?limit=100&until=" + followUpsEnd(), "/queue"))).contains(story(12));
    }

    @Test
    void eachAgentReachesOnlyTheirOwnClients() throws Exception {
        assertThat(call(BEN, mvc.get().uri("/api/v1/outreach/clients/" + OVERDUE + "/attempts"), 404)
                .get("code").stringValue()).isEqualTo("client-not-found");
        assertThat(call(BEN, logRequest(OVERDUE, "INBOUND", "BRANCH", "SERVICE", "CONNECTED", ""), 404)
                .get("code").stringValue()).isEqualTo("client-not-found");
        assertThat(call(MAYA, mvc.get().uri("/api/v1/outreach/clients/" + UUID.randomUUID() + "/attempts"), 404)
                .get("code").stringValue()).isEqualTo("client-not-found");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contact_attempt WHERE client_id = ?::uuid AND agent_id = ?",
                Integer.class, OVERDUE, BEN)).isZero();
    }

    @Test
    void onlyAgentsGetIn() throws Exception {
        assertThat(call(NADIA, mvc.get().uri("/api/v1/outreach/queue"), 403).get("code").stringValue())
                .isEqualTo("operation-forbidden");
        call(NADIA, mvc.get().uri("/api/v1/outreach/me/summary"), 403);
        call(NADIA, mvc.get().uri("/api/v1/outreach/clients/" + OVERDUE + "/attempts"), 403);
        call(DORA, mvc.get().uri("/api/v1/outreach/me"), 403);
    }

    // --- helpers ---------------------------------------------------------------------------------

    /** The end of today plus seven days, Singapore time: what the Follow-ups page asks for. */
    private static String followUpsEnd() {
        ZoneId sgt = ZoneId.of("Asia/Singapore");
        return LocalDate.now(sgt).plusDays(8).atStartOfDay(sgt).toInstant().toString();
    }

    private static List<String> clients(JsonNode queue) {
        return queue.get("items").values().stream().map(item -> item.get("client").get("clientId").stringValue())
                .toList();
    }

    private JsonNode get(String who, String uri, String documentedPath) throws Exception {
        MvcTestResult result = mvc.get().uri("/api/v1/outreach" + uri).header("Authorization", bearer(who)).exchange();
        assertThat(result).hasStatusOk();
        JsonNode body = json.readTree(result.getResponse().getContentAsString());
        assertThat(contract.check(contract.responseSchema(documentedPath, "get", 200, JSON), body))
                .as("GET " + uri + " matches the contract").isEmpty();
        return body;
    }

    private MockMvcTester.MockMvcRequestBuilder logRequest(String clientId, String direction, String channel,
            String purpose, String outcome, String extra) {
        return mvc.post().uri("/api/v1/outreach/clients/" + clientId + "/attempts")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"direction":"%s","purpose":"%s","channel":"%s","outcome":"%s"%s}"""
                        .formatted(direction, purpose, channel, outcome, extra));
    }

    private JsonNode log(String clientId, String outcome, String extra, int status) throws Exception {
        return call(MAYA, logRequest(clientId, "OUTBOUND", "PHONE", "RELATIONSHIP", outcome, extra), status);
    }

    /** Sends the request, asserts the status, and checks the body against what the contract documents for it. */
    private JsonNode call(String who, MockMvcTester.MockMvcRequestBuilder request, int status) throws Exception {
        MvcTestResult result = request.header("Authorization", bearer(who)).exchange();
        assertThat(result).hasStatus(status);
        JsonNode body = json.readTree(result.getResponse().getContentAsString());
        JsonNode schema = status < 400
                ? contract.responseSchema("/clients/{clientId}/attempts", "post", status, JSON)
                : contract.schema("Problem");
        assertThat(result.getResponse().getContentType()).startsWith(status < 400 ? JSON : PROBLEM);
        assertThat(contract.check(schema, body)).as("response matches the contract").isEmpty();
        return body;
    }
}

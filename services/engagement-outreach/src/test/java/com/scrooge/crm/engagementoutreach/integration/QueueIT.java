package com.scrooge.crm.engagementoutreach.integration;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.MutableClock;
import com.scrooge.crm.engagementoutreach.support.Postgres17;
import com.scrooge.crm.engagementoutreach.support.StubServer;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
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
 * The Agent's queue and home-page counts, from Outreach's own rows. The clock stands at
 * Wednesday 4 November 2026, 10:00 SGT; each test uses its own Agent so the rows of one test
 * never show in another's lists. Client Management is never asked.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.mode=integrated")
@AutoConfigureMockMvc
@Import({TestJwt.Config.class, MutableClock.Config.class})
class QueueIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final StubServer STUB = startStub();

    /** Times in UTC; SGT is eight hours ahead. Today in SGT ends at 2026-11-04T16:00:00Z. */
    private static final Instant TUESDAY_15_SGT = Instant.parse("2026-11-03T07:00:00Z");
    private static final Instant TODAY_08_SGT = Instant.parse("2026-11-04T00:00:00Z");
    private static final Instant TODAY_16_SGT = Instant.parse("2026-11-04T08:00:00Z");
    private static final Instant TODAY_2359_SGT = Instant.parse("2026-11-04T15:59:00Z");
    private static final Instant TOMORROW_09_SGT = Instant.parse("2026-11-05T01:00:00Z");
    private static final Instant NEXT_WEEK_SGT = Instant.parse("2026-11-11T01:00:00Z");
    private static final Instant IN_TEN_DAYS_SGT = Instant.parse("2026-11-14T01:00:00Z");

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    private final String agent = UUID.randomUUID().toString();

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

    // --- rows --------------------------------------------------------------------------------------

    /** An attempt; {@code entity} null is a row the previous release wrote. */
    private UUID attempt(String agentId, UUID clientId, String entity, String direction, String outcome,
            Instant occurredAt, Instant callbackAt) {
        UUID attemptId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO contact_attempt (attempt_id, client_id, legal_entity_id, agent_id, direction, channel, purpose,
                    outcome, callback_at, occurred_at, recorded_at, recorded_by, idempotency_key, source)
                VALUES (?, ?, ?, ?, ?, 'PHONE', ?, ?, ?, ?, ?, ?, ?, 'AGENT')""",
                attemptId, clientId, entity, agentId, direction, direction.equals("INBOUND") ? "SERVICE" : "RELATIONSHIP",
                outcome, callbackAt == null ? null : Timestamp.from(callbackAt), Timestamp.from(occurredAt),
                Timestamp.from(occurredAt), agentId, UUID.randomUUID().toString());
        return attemptId;
    }

    private UUID callback(String agentId, String entity, Instant dueAt, String status) {
        UUID clientId = UUID.randomUUID();
        // Requested a month ago, so the request is not a contact this week.
        UUID source = attempt(agentId, clientId, entity, "OUTBOUND", "CALLBACK_REQUESTED",
                Instant.parse("2026-10-05T02:00:00Z"), dueAt);
        UUID callbackId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO scheduled_callback (callback_id, client_id, legal_entity_id, agent_id, due_at,
                    source_attempt_id, status, resolved_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", callbackId, clientId, entity, agentId, Timestamp.from(dueAt), source,
                status, status.equals("OPEN") ? null : Timestamp.from(dueAt));
        return callbackId;
    }

    private UUID callback(Instant dueAt) {
        return callback(agent, "sg", dueAt, "OPEN");
    }

    // --- requests ----------------------------------------------------------------------------------

    private MvcTestResult get(String path) {
        return mvc.get().uri("/api/v1/outreach" + path).header("Authorization", bearer(agent)).exchange();
    }

    private JsonNode body(MvcTestResult result) throws Exception {
        assertThat(result).hasStatusOk().hasHeader("Cache-Control", "no-store");
        return json.readTree(result.getResponse().getContentAsString());
    }

    private List<JsonNode> items(String path) throws Exception {
        return new ArrayList<>(body(get(path)).get("items").values());
    }

    private static List<String> ids(List<JsonNode> items) {
        return items.stream().map(item -> item.get("itemId").stringValue()).toList();
    }

    // --- the queue -----------------------------------------------------------------------------------

    @Test
    void todayIsTheCallersOpenCallbacksDueBeforeMidnightOverdueFirst() throws Exception {
        UUID overdue = callback(TUESDAY_15_SGT);
        UUID later = callback(TODAY_16_SGT);
        UUID earlier = callback(TODAY_08_SGT);
        UUID lastMinute = callback(TODAY_2359_SGT);
        callback(TOMORROW_09_SGT);
        callback(agent, "sg", TODAY_16_SGT, "DONE");
        callback(agent, "sg", TODAY_16_SGT, "CANCELLED");

        List<JsonNode> items = items("/queue");

        assertThat(ids(items)).containsExactly(overdue.toString(), earlier.toString(), later.toString(),
                lastMinute.toString());
        JsonNode first = items.getFirst();
        assertThat(first.get("kind").stringValue()).isEqualTo("CALLBACK");
        assertThat(first.get("client").get("clientId").stringValue()).isNotBlank();
        assertThat(first.get("client").size()).isEqualTo(1);
        assertThat(first.get("dueAt").stringValue()).isEqualTo(TUESDAY_15_SGT.toString());
        assertThat(items).extracting(item -> item.get("overdue").booleanValue()).containsExactly(true, true, false, false);
        assertThat(items).extracting(item -> item.get("whyInQueue").stringValue()).containsExactly(
                "Callback overdue since 3 Nov 15:00", "Callback overdue since 4 Nov 08:00",
                "Callback due today at 16:00", "Callback due today at 23:59");
    }

    @Test
    void untilWidensTheWindowAndLimitCutsIt() throws Exception {
        callback(TUESDAY_15_SGT);
        callback(TODAY_16_SGT);
        UUID tomorrow = callback(TOMORROW_09_SGT);
        UUID nextWeek = callback(NEXT_WEEK_SGT);
        callback(IN_TEN_DAYS_SGT);

        // The Follow-ups page: the end of today plus seven days.
        List<JsonNode> followUps = items("/queue?limit=100&until=2026-11-11T16:00:00Z");
        assertThat(followUps).hasSize(4);
        assertThat(ids(followUps).subList(2, 4)).containsExactly(tomorrow.toString(), nextWeek.toString());
        assertThat(followUps.get(2).get("whyInQueue").stringValue()).isEqualTo("Callback due 5 Nov 09:00");

        assertThat(items("/queue?until=2026-11-11T16:00:00Z&limit=2")).hasSize(2);
        assertThat(items("/queue?limit=200")).hasSize(2);
        // Unknown parameters, such as the old kind filter, are ignored.
        assertThat(items("/queue?kind=CAMPAIGN_CALL")).hasSize(2);
    }

    @Test
    void otherAgentsAndOtherEntitiesStayOut() throws Exception {
        String ben = UUID.randomUUID().toString();
        callback(ben, "sg", TODAY_16_SGT, "OPEN");
        callback(agent, "hk", TODAY_16_SGT, "OPEN");
        UUID previousRelease = callback(agent, null, TODAY_16_SGT, "OPEN");
        UUID mine = callback(TODAY_08_SGT);

        assertThat(ids(items("/queue"))).containsExactly(mine.toString(), previousRelease.toString());
    }

    @Test
    void badParametersAreRefused() {
        assertThat(get("/queue?limit=0")).hasStatus(400);
        assertThat(get("/queue?limit=201")).hasStatus(400);
        assertThat(get("/queue?until=tomorrow")).hasStatus(400);
    }

    @Test
    void theQueueNeverAsksClientManagement() throws Exception {
        callback(TODAY_16_SGT);
        int before = STUB.hits(IntegrationFixtures.DECISIONS);

        items("/queue");
        body(get("/me/summary"));

        assertThat(STUB.hits(IntegrationFixtures.DECISIONS)).isEqualTo(before);
    }

    // --- the summary ---------------------------------------------------------------------------------

    @Test
    void theSummaryCountsCallbacksDueTodayAndClientsContactedThisWeek() throws Exception {
        callback(TUESDAY_15_SGT);
        callback(TODAY_16_SGT);
        callback(agent, null, TODAY_2359_SGT, "OPEN");
        callback(TOMORROW_09_SGT);
        callback(agent, "sg", TODAY_08_SGT, "DONE");
        callback(agent, "hk", TODAY_08_SGT, "OPEN");

        UUID twice = UUID.randomUUID();
        attempt(agent, twice, "sg", "OUTBOUND", "NO_ANSWER", Instant.parse("2026-11-01T16:00:00Z"), null); // Mon 00:00
        attempt(agent, twice, "sg", "OUTBOUND", "CONNECTED", Instant.parse("2026-11-03T03:00:00Z"), null);
        attempt(agent, UUID.randomUUID(), null, "OUTBOUND", "CONNECTED", Instant.parse("2026-11-04T01:00:00Z"), null);
        attempt(agent, UUID.randomUUID(), "sg", "OUTBOUND", "CONNECTED", Instant.parse("2026-11-01T15:59:00Z"), null); // Sun
        attempt(agent, UUID.randomUUID(), "sg", "INBOUND", "CONNECTED", Instant.parse("2026-11-03T03:00:00Z"), null);
        attempt(agent, UUID.randomUUID(), "hk", "OUTBOUND", "CONNECTED", Instant.parse("2026-11-03T03:00:00Z"), null);
        attempt(UUID.randomUUID().toString(), UUID.randomUUID(), "sg", "OUTBOUND", "CONNECTED",
                Instant.parse("2026-11-03T03:00:00Z"), null);

        JsonNode summary = body(get("/me/summary"));

        assertThat(summary.size()).isEqualTo(1);
        assertThat(summary.get("totals").get("callbacksDueToday").intValue()).isEqualTo(3);
        assertThat(summary.get("totals").get("contactedThisWeek").intValue()).isEqualTo(2);
        assertThat(summary.get("totals").size()).isEqualTo(2);
    }

    @Test
    void aNewAgentHasNothing() throws Exception {
        assertThat(items("/queue")).isEmpty();
        JsonNode totals = body(get("/me/summary")).get("totals");
        assertThat(totals.get("callbacksDueToday").intValue()).isZero();
        assertThat(totals.get("contactedThisWeek").intValue()).isZero();
    }
}

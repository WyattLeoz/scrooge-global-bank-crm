package com.scrooge.crm.engagementoutreach.integration;

import static com.scrooge.crm.engagementoutreach.support.MutableClock.WEDNESDAY_10_SGT;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.MutableClock;
import com.scrooge.crm.engagementoutreach.support.Postgres17;
import com.scrooge.crm.engagementoutreach.support.StubServer;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Logging an attempt over HTTP, in integrated mode with Client Management allowing every
 * write. Each test uses its own Agent and new client ids, with the clock standing at Wednesday
 * 10:00 SGT, so no test depends on another's rows or on when it runs.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.mode=integrated")
@AutoConfigureMockMvc
@Import({TestJwt.Config.class, MutableClock.Config.class})
class LogAttemptIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final StubServer STUB = startStub();
    private static final Instant NOW = WEDNESDAY_10_SGT;
    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH)
            .withZone(ZoneId.of("Asia/Singapore"));

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    private final String agent = UUID.randomUUID().toString();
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

    // --- requests --------------------------------------------------------------------------------

    /** A body as the frontend sends it; {@code extra} is appended inside the object. */
    private static String body(String direction, String channel, String outcome, String extra) {
        String purpose = direction.equals("INBOUND") ? "SERVICE" : "RELATIONSHIP";
        return """
                {"direction":"%s","purpose":"%s","channel":"%s","outcome":"%s"%s}"""
                .formatted(direction, purpose, channel, outcome, extra);
    }

    private static String call(String outcome) {
        return body("OUTBOUND", "PHONE", outcome, "");
    }

    private static String at(Instant occurredAt) {
        return ",\"occurredAt\":\"" + occurredAt + "\"";
    }

    private static String acknowledging(String... codes) {
        return ",\"acknowledgedViolations\":[" + String.join(",", List.of(codes).stream()
                .map(code -> "\"" + code + "\"").toList()) + "]";
    }

    private MvcTestResult log(UUID clientId, String body, String key) {
        return mvc.post().uri("/api/v1/outreach/clients/{id}/attempts", clientId)
                .header("Authorization", bearer(agent))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult log(String body) {
        return log(client, body, UUID.randomUUID().toString());
    }

    private JsonNode created(String body) throws Exception {
        MvcTestResult result = log(body);
        assertThat(result).hasStatus(201).hasHeader("Cache-Control", "no-store");
        return json.readTree(result.getResponse().getContentAsString());
    }

    private List<String> codes(MvcTestResult result) throws Exception {
        List<String> codes = new ArrayList<>();
        json.readTree(result.getResponse().getContentAsString()).get("violations")
                .forEach(v -> codes.add(v.get("code").stringValue()));
        return codes;
    }

    private int attempts() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM contact_attempt WHERE client_id = ?", Integer.class, client);
    }

    private List<String> events() {
        return jdbc.queryForList("SELECT event_type FROM domain_event WHERE client_id = ? ORDER BY occurred_at, event_type",
                String.class, client);
    }

    // --- recording -------------------------------------------------------------------------------

    @Test
    void aCallIsRecordedForTheCallerInTheConfiguredEntity() throws Exception {
        JsonNode response = created(body("OUTBOUND", "PHONE", "CONNECTED", ",\"notes\":\"Asked about rates\""
                + ",\"durationSec\":120,\"callbackAt\":null,\"acknowledgedViolations\":[]"));

        JsonNode attempt = response.get("attempt");
        assertThat(attempt.get("agentId").stringValue()).isEqualTo(agent);
        assertThat(attempt.get("occurredAt").stringValue()).isEqualTo(NOW.toString());
        assertThat(attempt.get("recordedAt").stringValue()).isEqualTo(NOW.toString());
        assertThat(attempt.get("purpose").stringValue()).isEqualTo("RELATIONSHIP");
        assertThat(attempt.get("notes").stringValue()).isEqualTo("Asked about rates");
        assertThat(attempt.get("durationSec").intValue()).isEqualTo(120);
        assertThat(attempt.get("backdated").booleanValue()).isFalse();
        assertThat(attempt.get("ruleOverrides").size()).isZero();
        assertThat(attempt.has("campaignId")).isFalse();
        assertThat(response.get("summary").stringValue()).isEqualTo("Recorded a phone call: connected.");
        assertThat(response.get("effects").get("warnings").size()).isZero();
        assertThat(jdbc.queryForMap("SELECT agent_id, recorded_by, legal_entity_id FROM contact_attempt "
                + "WHERE client_id = ? AND campaign_id IS NULL", client))
                .isEqualTo(Map.of("agent_id", agent, "recorded_by", agent, "legal_entity_id", "sg"));
        assertThat(events()).containsExactly("ATTEMPT_LOGGED");

        JsonNode asked = json.readTree(STUB.bodies(IntegrationFixtures.DECISIONS).getLast());
        assertThat(asked.get("action").stringValue()).isEqualTo("RECORD_OUTREACH");
        assertThat(asked.get("clientId").stringValue()).isEqualTo(client.toString());
        assertThat(asked.get("requestingActorId").stringValue()).isEqualTo(agent);
        assertThat(asked.get("legalEntityId").stringValue()).isEqualTo("sg");
    }

    @Test
    void summariesNameTheContactAndNoClient() throws Exception {
        assertThat(created(body("INBOUND", "BRANCH", "CONNECTED", "")).get("summary").stringValue())
                .isEqualTo("Recorded a branch visit: connected.");
        assertThat(created(body("INBOUND", "SMS", "INTERESTED", "")).get("summary").stringValue())
                .isEqualTo("Recorded a text message from the client: interested.");
        assertThat(created(body("INBOUND", "EMAIL", "CONVERTED", "")).get("summary").stringValue())
                .isEqualTo("Recorded an email from the client: converted.");
    }

    // --- the contact rules that stay ---------------------------------------------------------------

    @Test
    void aSecondOutboundContactTheSameDayNeedsAnAcknowledgement() throws Exception {
        created(body("OUTBOUND", "SMS", "CONNECTED", at(NOW.minus(Duration.ofHours(1)))));

        MvcTestResult refused = log(call("CONNECTED"));
        assertThat(refused).hasStatus(409);
        assertThat(refused).bodyJson().extractingPath("$.code").isEqualTo("contact-rule-violation");
        assertThat(codes(refused)).containsExactly("DAILY_LIMIT");
        assertThat(refused).bodyJson().extractingPath("$.violations[0].message")
                .isEqualTo("Already contacted today at 09:00");
        assertThat(refused).bodyJson().extractingPath("$.violations[0].availableFrom")
                .isEqualTo("2026-11-04T16:00:00Z");
        assertThat(attempts()).isEqualTo(1);

        JsonNode acknowledged = created(body("OUTBOUND", "PHONE", "CONNECTED", acknowledging("DAILY_LIMIT")));
        assertThat(acknowledged.get("attempt").get("ruleOverrides").get(0).stringValue()).isEqualTo("DAILY_LIMIT");
        assertThat(acknowledged.get("effects").get("warnings").get(0).stringValue())
                .isEqualTo("Logged despite: DAILY_LIMIT");
        assertThat(events()).containsExactly("ATTEMPT_LOGGED", "ATTEMPT_LOGGED", "CONTACT_RULE_OVERRIDDEN");
    }

    @Test
    void notInterestedStartsACooldown() throws Exception {
        Instant twoDaysAgo = NOW.minus(Duration.ofDays(2));
        JsonNode notInterested = created(body("OUTBOUND", "PHONE", "NOT_INTERESTED", at(twoDaysAgo)));
        assertThat(notInterested.get("effects").get("cooldownUntil").stringValue())
                .isEqualTo(twoDaysAgo.plus(Duration.ofDays(30)).toString());
        assertThat(notInterested.get("attempt").get("backdated").booleanValue()).isTrue();
        assertThat(notInterested.get("effects").get("warnings").get(0).stringValue())
                .isEqualTo("Logged more than 24 hours after it happened: contact limits were not checked");

        MvcTestResult refused = log(call("CONNECTED"));
        assertThat(refused).hasStatus(409);
        assertThat(codes(refused)).containsExactly("COOLDOWN");
        assertThat(created(body("OUTBOUND", "PHONE", "CONNECTED", acknowledging("COOLDOWN")))
                .get("attempt").get("ruleOverrides").get(0).stringValue()).isEqualTo("COOLDOWN");
    }

    @Test
    void theFifthOutboundContactInThirtyDaysNeedsAnAcknowledgement() throws Exception {
        for (int daysAgo : List.of(25, 18, 10, 3)) {
            created(body("OUTBOUND", "PHONE", "NO_ANSWER", at(NOW.minus(Duration.ofDays(daysAgo)))));
        }

        MvcTestResult refused = log(call("CONNECTED"));

        assertThat(refused).hasStatus(409);
        assertThat(codes(refused)).containsExactly("ROLLING_LIMIT");
    }

    @Test
    void rulesThatLeftWithTheClientCopyNoLongerApply() throws Exception {
        // Three unanswered calls once made a client UNREACHABLE; an SMS opt-out suppressed the
        // channel; a closed or unverified client in Client Management blocked the write. Only
        // Client Management's decision and Outreach's own rows count now.
        for (int daysAgo : List.of(9, 6, 3)) {
            created(body("OUTBOUND", "PHONE", "NO_ANSWER", at(NOW.minus(Duration.ofDays(daysAgo)))));
        }

        JsonNode fourth = created(call("NO_ANSWER"));

        assertThat(fourth.get("attempt").get("ruleOverrides").size()).isZero();
        assertThat(fourth.get("effects").get("warnings").size()).isZero();
    }

    @Test
    void inboundContactIsNeverChecked() throws Exception {
        created(call("CONNECTED"));

        assertThat(created(body("INBOUND", "PHONE", "CONNECTED", "")).get("effects").get("warnings").size()).isZero();
    }

    // --- callbacks ---------------------------------------------------------------------------------

    @Test
    void aCallbackRequestBooksACallbackForTheCaller() throws Exception {
        Instant due = NOW.plus(Duration.ofDays(2)).plus(Duration.ofHours(5));

        JsonNode response = created(body("OUTBOUND", "PHONE", "CALLBACK_REQUESTED", ",\"callbackAt\":\"" + due + "\""));

        JsonNode callback = response.get("effects").get("callback");
        assertThat(callback.get("dueAt").stringValue()).isEqualTo(due.toString());
        assertThat(response.get("summary").stringValue())
                .isEqualTo("Recorded a phone call: callback requested for " + DAY_TIME.format(due) + ".");
        assertThat(jdbc.queryForMap("SELECT agent_id, status, legal_entity_id FROM scheduled_callback WHERE callback_id = ?",
                UUID.fromString(callback.get("callbackId").stringValue())))
                .isEqualTo(Map.of("agent_id", agent, "status", "OPEN", "legal_entity_id", "sg"));
    }

    @Test
    void aPendingCallbackNeedsAnAcknowledgementAndTheContactCompletesIt() throws Exception {
        Instant due = NOW.plus(Duration.ofDays(1));
        JsonNode requested = created(body("OUTBOUND", "PHONE", "CALLBACK_REQUESTED",
                at(NOW.minus(Duration.ofDays(2))) + ",\"callbackAt\":\"" + due + "\""));
        String callbackId = requested.get("effects").get("callback").get("callbackId").stringValue();

        MvcTestResult refused = log(call("CONNECTED"));
        assertThat(refused).hasStatus(409);
        assertThat(codes(refused)).containsExactly("CALLBACK_PENDING");
        assertThat(refused).bodyJson().extractingPath("$.violations[0].message")
                .isEqualTo("Callback scheduled for " + DAY_TIME.format(due));

        JsonNode done = created(body("OUTBOUND", "PHONE", "CONNECTED", acknowledging("CALLBACK_PENDING")));
        assertThat(done.get("effects").get("resolvedCallbackId").stringValue()).isEqualTo(callbackId);
        assertThat(jdbc.queryForObject("SELECT status FROM scheduled_callback WHERE callback_id = ?", String.class,
                UUID.fromString(callbackId))).isEqualTo("DONE");
    }

    @Test
    void aNewCallbackRequestReplacesTheOpenOne() throws Exception {
        JsonNode first = created(body("OUTBOUND", "PHONE", "CALLBACK_REQUESTED",
                at(NOW.minus(Duration.ofDays(2))) + ",\"callbackAt\":\"" + NOW.plus(Duration.ofDays(1)) + "\""));
        String firstId = first.get("effects").get("callback").get("callbackId").stringValue();

        JsonNode second = created(body("INBOUND", "PHONE", "CALLBACK_REQUESTED",
                ",\"callbackAt\":\"" + NOW.plus(Duration.ofDays(3)) + "\""));

        assertThat(second.get("effects").get("resolvedCallbackId").stringValue()).isEqualTo(firstId);
        assertThat(jdbc.queryForList("SELECT status FROM scheduled_callback WHERE client_id = ? ORDER BY due_at",
                String.class, client)).containsExactly("CANCELLED", "OPEN");
    }

    @Test
    void aContactBeforeTheCallbackWasRequestedLeavesItOpen() throws Exception {
        created(body("OUTBOUND", "PHONE", "CALLBACK_REQUESTED",
                at(NOW.minus(Duration.ofDays(1))) + ",\"callbackAt\":\"" + NOW.plus(Duration.ofDays(1)) + "\""));

        JsonNode earlier = created(body("INBOUND", "BRANCH", "CONNECTED", at(NOW.minus(Duration.ofDays(3)))));

        assertThat(earlier.get("effects").has("resolvedCallbackId")
                && !earlier.get("effects").get("resolvedCallbackId").isNull()).isFalse();
        assertThat(jdbc.queryForObject("SELECT status FROM scheduled_callback WHERE client_id = ?", String.class, client))
                .isEqualTo("OPEN");
    }

    // --- do not contact ----------------------------------------------------------------------------

    @Test
    void doNotContactClosesTheClientToLaterOutboundContact() throws Exception {
        Instant twoDaysAgo = NOW.minus(Duration.ofDays(2));
        JsonNode dnc = created(body("OUTBOUND", "PHONE", "DO_NOT_CONTACT", at(twoDaysAgo)));
        assertThat(dnc.get("effects").get("closure").get("reason").stringValue()).isEqualTo("DO_NOT_CONTACT");
        assertThat(dnc.get("summary").stringValue())
                .isEqualTo("Recorded a phone call: do not contact. Outreach to this client is now closed.");
        assertThat(jdbc.queryForMap("SELECT closed_by, legal_entity_id FROM client_closure WHERE client_id = ?", client))
                .isEqualTo(Map.of("closed_by", agent, "legal_entity_id", "sg"));
        assertThat(events()).containsExactly("ATTEMPT_LOGGED", "CLIENT_OUTREACH_CLOSED");

        MvcTestResult after = log(body("OUTBOUND", "EMAIL", "CONNECTED", acknowledging("CLOSED")));
        assertThat(after).hasStatus(422);
        assertThat(after).bodyJson().extractingPath("$.code").isEqualTo("contact-hard-block");
        assertThat(codes(after)).containsExactly("CLOSED");

        // A call made before the closure can still be recorded, and so can the client getting in touch.
        assertThat(log(body("OUTBOUND", "PHONE", "CONNECTED", at(twoDaysAgo.minus(Duration.ofDays(1))))))
                .hasStatus(201);
        assertThat(log(body("INBOUND", "BRANCH", "CONNECTED", ""))).hasStatus(201);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM client_closure WHERE client_id = ? AND reopened_at IS NULL",
                Integer.class, client)).isEqualTo(1);
    }

    @Test
    void aClosureFromThePreviousReleaseStillBlocks() {
        jdbc.update("""
                INSERT INTO client_closure (closure_id, client_id, reason, closed_by, closed_at)
                VALUES (?, ?, 'DECEASED', 'someone', ?)""", UUID.randomUUID(), client,
                java.sql.Timestamp.from(NOW.minus(Duration.ofDays(40))));

        assertThat(log(call("CONNECTED"))).hasStatus(422);
    }

    // --- idempotency, concurrency ----------------------------------------------------------------

    @Test
    void theSameIdempotencyKeyReturnsTheSameAnswerAndOneRow() throws Exception {
        String key = "retry-" + UUID.randomUUID();

        MvcTestResult first = log(client, call("NO_ANSWER"), key);
        MvcTestResult again = log(client, call("NO_ANSWER"), key);

        assertThat(first).hasStatus(201);
        assertThat(again).hasStatus(200);
        assertThat(json.readTree(again.getResponse().getContentAsString()))
                .isEqualTo(json.readTree(first.getResponse().getContentAsString()));
        assertThat(attempts()).isEqualTo(1);

        MvcTestResult otherClient = log(UUID.randomUUID(), call("NO_ANSWER"), key);
        assertThat(otherClient).hasStatus(422);
        assertThat(otherClient).bodyJson().extractingPath("$.code").isEqualTo("idempotency-key-reused");
    }

    @Test
    void aRetryOfAnAttemptThePreviousReleaseLoggedGetsItsAnswerInTodaysShape() throws Exception {
        String key = "old-" + UUID.randomUUID();
        JsonNode first = json.readTree(log(client, call("CONNECTED"), key).getResponse().getContentAsString());
        // Rewrite the stored answer in the previous release's shape.
        jdbc.update("""
                UPDATE attempt_log_response
                SET response = jsonb_set(jsonb_set(jsonb_set(response,
                        '{effects,stateChange}', '{"from":"QUIET","to":"ACTIVE","reasonCode":"CONTACTED"}'),
                        '{effects,membershipChanges}', '[{"campaignName":"Promo","to":"ELIGIBLE"}]'),
                        '{attempt,campaignId}', 'null') || '{"summary":"Tan Wei Ling moved Quiet → Active"}'
                WHERE attempt_id = ?""", UUID.fromString(first.get("attempt").get("attemptId").stringValue()));

        MvcTestResult replay = log(client, call("CONNECTED"), key);

        assertThat(replay).hasStatus(200);
        JsonNode body = json.readTree(replay.getResponse().getContentAsString());
        assertThat(body.get("attempt")).isEqualTo(first.get("attempt"));
        assertThat(body.get("effects").has("stateChange")).isFalse();
        assertThat(body.get("effects").has("membershipChanges")).isFalse();
    }

    @Test
    void ofTwoRacingOutboundCallsOnlyOneGetsThroughUnacknowledged() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<MvcTestResult>> results = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Callable<MvcTestResult> task = () -> {
                start.await();
                return log(call("CONNECTED"));
            };
            results.add(pool.submit(task));
        }
        start.countDown();
        List<MvcTestResult> done = new ArrayList<>();
        for (Future<MvcTestResult> result : results) {
            done.add(result.get());
        }
        pool.shutdown();

        assertThat(done).extracting(r -> r.getResponse().getStatus()).containsExactlyInAnyOrder(201, 409);
        MvcTestResult refused = done.stream().filter(r -> r.getResponse().getStatus() == 409).findFirst().orElseThrow();
        assertThat(codes(refused)).containsExactly("DAILY_LIMIT");
        assertThat(attempts()).isEqualTo(1);
    }

    // --- refusals ----------------------------------------------------------------------------------

    @Test
    void invalidRequestsAre422WithTheFields() {
        MvcTestResult future = log(body("OUTBOUND", "PHONE", "CONNECTED", at(NOW.plus(Duration.ofMinutes(10)))));
        assertThat(future).hasStatus(422);
        assertThat(future).bodyJson().extractingPath("$.code").isEqualTo("validation-failed");
        assertThat(future).bodyJson().extractingPath("$.fields[0].field").isEqualTo("occurredAt");

        assertThat(log(body("OUTBOUND", "PHONE", "CONNECTED", at(NOW.minus(Duration.ofDays(31)))))).hasStatus(422);
        assertThat(log(call("CALLBACK_REQUESTED"))).hasStatus(422);
        assertThat(log(body("INBOUND", "PHONE", "NO_ANSWER", ""))).hasStatus(422);

        MvcTestResult campaign = log("""
                {"direction":"OUTBOUND","purpose":"CAMPAIGN","channel":"PHONE","outcome":"CONNECTED"}""");
        assertThat(campaign).hasStatus(422);
        assertThat(campaign).bodyJson().extractingPath("$.fields[0].field").isEqualTo("purpose");
        assertThat(attempts()).isZero();
    }

    @Test
    void fieldsTheServiceDoesNotTakeAreRefused() {
        assertThat(log(body("OUTBOUND", "PHONE", "CONNECTED", ",\"campaignId\":null"))).hasStatus(400);
        assertThat(log(body("OUTBOUND", "PHONE", "CONNECTED", ",\"campaignId\":\"" + UUID.randomUUID() + "\"")))
                .hasStatus(400);
        assertThat(log(body("OUTBOUND", "PHONE", "CONNECTED", ",\"agentId\":\"someone-else\""))).hasStatus(400);
        assertThat(log(body("OUTBOUND", "PHONE", "CONNECTED", acknowledging("CHANNEL_SUPPRESSED")))).hasStatus(400);
        assertThat(log(body("OUTBOUND", "PHONE", "CONNECTED", ",\"notes\":\"" + "x".repeat(2001) + "\"")))
                .hasStatus(400);
        assertThat(mvc.post().uri("/api/v1/outreach/clients/{id}/attempts", client).header("Authorization", bearer(agent))
                .contentType(MediaType.APPLICATION_JSON).content(call("CONNECTED")).exchange())
                .hasStatus(400);   // no Idempotency-Key
        assertThat(attempts()).isZero();
    }

    @Test
    void clientManagementDecidesFirst() throws Exception {
        IntegrationFixtures.decides(STUB, asked -> false);
        MvcTestResult denied = log(call("CONNECTED"));
        assertThat(denied).hasStatus(404);
        assertThat(denied).bodyJson().extractingPath("$.code").isEqualTo("client-not-found");

        STUB.answer(IntegrationFixtures.DECISIONS, 500, "{}");
        MvcTestResult unavailable = log(call("CONNECTED"));
        assertThat(unavailable).hasStatus(503).hasHeader("Retry-After", "5");
        assertThat(unavailable).bodyJson().extractingPath("$.code").isEqualTo("dependency-unavailable");

        assertThat(attempts()).isZero();
        assertThat(events()).isEmpty();
    }
}

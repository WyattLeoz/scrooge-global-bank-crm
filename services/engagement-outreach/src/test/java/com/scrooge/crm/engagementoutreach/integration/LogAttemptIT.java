package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.BEN;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.NADIA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
import tools.jackson.databind.ObjectMapper;

/**
 * The write path (spec §9) over HTTP on the demo seed. Each test works on its own story client,
 * so the tests don't depend on each other's writes.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.demo.seed-on-startup=true")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class LogAttemptIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final UUID TAN = story(1);
    private static final UUID RAJESH = story(2);
    private static final UUID AHMAD = story(3);
    private static final UUID SITI = story(4);
    private static final UUID MARCUS = story(5);
    private static final UUID VINCENT = story(6);
    private static final UUID NURUL = story(7);
    private static final UUID GRACE = story(9);
    private static final UUID HAFIZ = story(10);
    private static final UUID FD = UUID.fromString("ca000000-0000-4000-8000-000000000001");
    private static final UUID BUSINESS = UUID.fromString("ca000000-0000-4000-8000-000000000002");
    private static final UUID REACTIVATION = UUID.fromString("ca000000-0000-4000-8000-000000000003");

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    private static UUID story(int n) {
        return UUID.fromString("5e1e0000-0000-4000-8000-%012d".formatted(n));
    }

    /** A request body; {@code extra} is appended inside the object, e.g. {@code ,"occurredAt":"..."}. */
    private static String body(String direction, String channel, String purpose, UUID campaignId, String outcome,
            String extra) {
        return """
                {"direction":"%s","channel":"%s","purpose":"%s","campaignId":%s,"outcome":"%s"%s}"""
                .formatted(direction, channel, purpose, campaignId == null ? "null" : "\"" + campaignId + "\"",
                        outcome, extra);
    }

    private static String at(Instant instant) {
        return ",\"occurredAt\":\"" + instant + "\"";
    }

    private MvcTestResult log(String who, UUID clientId, String body, String key) {
        return mvc.post().uri("/api/v1/outreach/clients/{id}/attempts", clientId)
                .header("Authorization", bearer(who))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult log(UUID clientId, String body) {
        return log(MAYA, clientId, body, UUID.randomUUID().toString());
    }

    private int agentAttempts(UUID clientId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM contact_attempt WHERE client_id = ? AND source = 'AGENT'",
                Integer.class, clientId);
    }

    private String state(UUID clientId) {
        return jdbc.queryForObject("SELECT state FROM engagement_state WHERE client_id = ?", String.class, clientId);
    }

    private String membership(UUID campaignId, UUID clientId) {
        return jdbc.queryForObject("SELECT status FROM campaign_membership WHERE campaign_id = ? AND client_id = ?",
                String.class, campaignId, clientId);
    }

    // --- demo moments --------------------------------------------------------------------------

    @Test
    void rajeshsThirdUnansweredCallMakesHimUnreachableAndOnlyOneOfTwoRacingCallsCounts() throws Exception {
        // Two tabs log his third call at once. The per-client lock lets exactly one through; the
        // other then finds him unreachable with the campaign cap used up.
        String call = body("OUTBOUND", "PHONE", "RELATIONSHIP", REACTIVATION, "NO_ANSWER", "");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<MvcTestResult>> results = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Callable<MvcTestResult> task = () -> {
                start.await();
                return log(RAJESH, call);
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
        MvcTestResult created = done.stream().filter(r -> r.getResponse().getStatus() == 201).findFirst().orElseThrow();
        var body = assertThat(created).bodyJson();
        body.extractingPath("$.summary")
                .isEqualTo("Rajesh Kumar moved Dormant → Unreachable and was removed from all queues");
        body.extractingPath("$.effects.stateChange.to").isEqualTo("UNREACHABLE");
        body.extractingPath("$.effects.stateChange.reasonCode").isEqualTo("FAILED_CALLS_WHILE_DORMANT");
        body.extractingPath("$.effects.membershipChanges[?(@.campaignName == 'Relationship Reactivation')].to")
                .asArray().containsExactly("SUPPRESSED");
        body.extractingPath("$.attempt.attemptNumberInCampaign").isEqualTo(3);
        body.extractingPath("$.attempt.priorityAtContact.score").isEqualTo(44);
        assertThat(state(RAJESH)).isEqualTo("UNREACHABLE");
        assertThat(membership(REACTIVATION, RAJESH)).isEqualTo("SUPPRESSED");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM contact_attempt WHERE client_id = ? AND campaign_id = ?""", Integer.class,
                RAJESH, REACTIVATION)).isEqualTo(3);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM engagement_transition WHERE client_id = ? AND to_state = 'UNREACHABLE'""",
                Integer.class, RAJESH)).isEqualTo(1);
    }

    @Test
    void ahmadAsksNotToBeContactedAndIsClosedForGood() {
        Instant twoDaysAgo = Instant.now().minus(Duration.ofDays(2));
        MvcTestResult dnc = log(AHMAD, body("OUTBOUND", "PHONE", "RELATIONSHIP", null, "DO_NOT_CONTACT", at(twoDaysAgo)));

        assertThat(dnc).hasStatus(201);
        assertThat(dnc).bodyJson().extractingPath("$.effects.closure.reason").isEqualTo("DO_NOT_CONTACT");
        assertThat(dnc).bodyJson().extractingPath("$.summary")
                .isEqualTo("Ahmad Fadzil moved Active → Closed and was removed from all queues");
        assertThat(state(AHMAD)).isEqualTo("CLOSED");

        // An outbound contact after the closure is refused, acknowledged or not.
        MvcTestResult after = log(AHMAD, body("OUTBOUND", "PHONE", "RELATIONSHIP", null, "CONNECTED",
                ",\"acknowledgedViolations\":[\"CLOSED\"]"));
        assertThat(after).hasStatus(422);
        assertThat(after).bodyJson().extractingPath("$.code").isEqualTo("contact-hard-block");
        assertThat(after).bodyJson().extractingPath("$.violations[0].code").isEqualTo("CLOSED");

        // A genuine call made before the closure can still be recorded.
        assertThat(log(AHMAD, body("OUTBOUND", "PHONE", "RELATIONSHIP", null, "CONNECTED",
                at(twoDaysAgo.minus(Duration.ofDays(1)))))).hasStatus(201);
        assertThat(state(AHMAD)).isEqualTo("CLOSED");
    }

    @Test
    void phoningNurulNeedsAnAcknowledgement() {
        String call = body("OUTBOUND", "PHONE", "CAMPAIGN", FD, "CONNECTED", "");
        MvcTestResult refused = log(NURUL, call);

        assertThat(refused).hasStatus(409);
        assertThat(refused).bodyJson().extractingPath("$.code").isEqualTo("contact-rule-violation");
        assertThat(refused).bodyJson().extractingPath("$.violations[*].code").asArray()
                .containsExactly("CHANNEL_SUPPRESSED");
        assertThat(refused).bodyJson().extractingPath("$.violations[0].message")
                .isEqualTo("Phone is suppressed for this client");

        MvcTestResult acknowledged = log(NURUL, body("OUTBOUND", "PHONE", "CAMPAIGN", FD, "CONNECTED",
                ",\"acknowledgedViolations\":[\"CHANNEL_SUPPRESSED\"]"));
        assertThat(acknowledged).hasStatus(201);
        assertThat(acknowledged).bodyJson().extractingPath("$.attempt.ruleOverrides").asArray()
                .containsExactly("CHANNEL_SUPPRESSED");
        assertThat(acknowledged).bodyJson().extractingPath("$.effects.warnings[0]")
                .isEqualTo("Logged despite: CHANNEL_SUPPRESSED");
    }

    @Test
    void tanSaysInterestedThenConvertsTheSameDay() {
        MvcTestResult interested = log(TAN, body("OUTBOUND", "PHONE", "CAMPAIGN", FD, "INTERESTED", ""));
        assertThat(interested).hasStatus(201);
        assertThat(interested).bodyJson().extractingPath("$.summary").isEqualTo("Tan Wei Ling moved Quiet → Active");
        assertThat(interested).bodyJson().extractingPath("$.attempt.priorityAtContact.score").isEqualTo(85);

        MvcTestResult converted = log(TAN, body("OUTBOUND", "PHONE", "CAMPAIGN", FD, "CONVERTED", ""));
        assertThat(converted).hasStatus(201);
        assertThat(converted).bodyJson().extractingPath("$.summary")
                .isEqualTo("Tan Wei Ling converted in 12-month Fixed Deposit Promo");
        // Her FD score after "Interested" is the spec's worked example.
        assertThat(converted).bodyJson().extractingPath("$.attempt.priorityAtContact.score").isEqualTo(97);
        assertThat(converted).bodyJson().extractingPath("$.attempt.attemptNumberInCampaign").isEqualTo(2);
        assertThat(membership(FD, TAN)).isEqualTo("CONVERTED");
        assertThat(membership(REACTIVATION, TAN)).isEqualTo("INELIGIBLE");
    }

    @Test
    void aCallLoggedThreeDaysLatePastTheCapIsRecordedNotPrevented() {
        MvcTestResult late = log(GRACE, body("OUTBOUND", "PHONE", "CAMPAIGN", BUSINESS, "NO_ANSWER",
                at(Instant.now().minus(Duration.ofDays(3)))));

        assertThat(late).hasStatus(201);
        assertThat(late).bodyJson().extractingPath("$.attempt.backdated").isEqualTo(true);
        assertThat(late).bodyJson().extractingPath("$.effects.warnings[0]").asString()
                .contains("contact limits were not checked");
    }

    @Test
    void hafizWalkingIntoTheBranchBringsHimBack() {
        MvcTestResult visit = log(HAFIZ, body("INBOUND", "BRANCH", "SERVICE", null, "CONNECTED", ""));

        assertThat(visit).hasStatus(201);
        assertThat(visit).bodyJson().extractingPath("$.summary").isEqualTo("Hafiz Rahman moved Unreachable → Active");
        assertThat(state(HAFIZ)).isEqualTo("ACTIVE");
    }

    @Test
    void anyLaterContactCompletesAnOpenCallback() {
        UUID callback = jdbc.queryForObject("SELECT callback_id FROM scheduled_callback WHERE client_id = ? AND status = 'OPEN'",
                UUID.class, SITI);

        MvcTestResult call = log(SITI, body("OUTBOUND", "PHONE", "RELATIONSHIP", null, "CONNECTED", ""));

        assertThat(call).bodyJson().extractingPath("$.effects.resolvedCallbackId").isEqualTo(callback.toString());
        assertThat(jdbc.queryForObject("SELECT status FROM scheduled_callback WHERE callback_id = ?", String.class,
                callback)).isEqualTo("DONE");
    }

    // --- idempotency and validation ----------------------------------------------------------------

    @Test
    void theSameIdempotencyKeyReturnsTheSameAnswerAndOneRow() throws Exception {
        String key = "retry-" + UUID.randomUUID();
        String call = body("OUTBOUND", "PHONE", "RELATIONSHIP", REACTIVATION, "NO_ANSWER", "");

        MvcTestResult first = log(MAYA, VINCENT, call, key);
        MvcTestResult again = log(MAYA, VINCENT, call, key);

        assertThat(first).hasStatus(201);
        assertThat(again).hasStatus(200);
        assertThat(json.readTree(again.getResponse().getContentAsString()))
                .isEqualTo(json.readTree(first.getResponse().getContentAsString()));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contact_attempt WHERE idempotency_key = ?", Integer.class,
                key)).isEqualTo(1);

        MvcTestResult otherClient = log(MAYA, MARCUS, call, key);
        assertThat(otherClient).hasStatus(422);
        assertThat(otherClient).bodyJson().extractingPath("$.code").isEqualTo("idempotency-key-reused");
    }

    @Test
    void invalidRequestsAre422WithTheFields() {
        int before = agentAttempts(SITI);
        MvcTestResult future = log(SITI, body("OUTBOUND", "PHONE", "RELATIONSHIP", null, "CONNECTED",
                at(Instant.now().plus(Duration.ofMinutes(10)))));
        assertThat(future).hasStatus(422);
        assertThat(future).bodyJson().extractingPath("$.fields[0].field").isEqualTo("occurredAt");

        assertThat(log(SITI, body("OUTBOUND", "PHONE", "RELATIONSHIP", null, "CONNECTED",
                at(Instant.now().minus(Duration.ofDays(31)))))).hasStatus(422);
        assertThat(log(SITI, body("INBOUND", "BRANCH", "SERVICE", FD, "CONNECTED", ""))).hasStatus(422);
        assertThat(log(SITI, body("OUTBOUND", "PHONE", "RELATIONSHIP", null, "CALLBACK_REQUESTED", "")))
                .hasStatus(422);
        assertThat(log(SITI, body("OUTBOUND", "PHONE", "CAMPAIGN", UUID.randomUUID(), "CONNECTED", "")))
                .hasStatus(422);
        assertThat(agentAttempts(SITI)).isEqualTo(before);
    }

    @Test
    void fieldsTheServerDerivesCannotBeSent() {
        assertThat(log(SITI, body("OUTBOUND", "PHONE", "RELATIONSHIP", null, "CONNECTED", ",\"agentId\":\"" + BEN + "\"")))
                .hasStatus(400);
        assertThat(log(SITI, body("OUTBOUND", "PHONE", "RELATIONSHIP", null, "CONNECTED", ",\"priority\":99")))
                .hasStatus(400);
        assertThat(log(SITI, body("OUTBOUND", "PHONE", "RELATIONSHIP", null, "CONNECTED",
                ",\"notes\":\"" + "x".repeat(2001) + "\""))).hasStatus(400);
        assertThat(mvc.post().uri("/api/v1/outreach/clients/{id}/attempts", SITI).header("Authorization", bearer(MAYA))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("OUTBOUND", "PHONE", "RELATIONSHIP", null, "CONNECTED", "")).exchange())
                .hasStatus(400);   // no Idempotency-Key
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contact_attempt WHERE client_id = ? AND agent_id = ?",
                Integer.class, SITI, BEN)).isZero();
    }

    @Test
    void onlyTheOwningAgentMayLog() {
        String call = body("OUTBOUND", "PHONE", "RELATIONSHIP", null, "CONNECTED", "");

        assertThat(log(BEN, MARCUS, call, UUID.randomUUID().toString())).hasStatus(404);
        assertThat(log(NADIA, MARCUS, call, UUID.randomUUID().toString())).hasStatus(403);
    }

    // --- callbacks -------------------------------------------------------------------------------------

    @Test
    void anAgentCancelsTheirOwnCallbackOnce() {
        UUID callback = jdbc.queryForObject("SELECT callback_id FROM scheduled_callback WHERE client_id = ? AND status = 'OPEN'",
                UUID.class, MARCUS);

        assertThat(mvc.delete().uri("/api/v1/outreach/callbacks/{id}", callback).header("Authorization", bearer(BEN))
                .exchange()).hasStatus(404);
        assertThat(mvc.delete().uri("/api/v1/outreach/callbacks/{id}", callback).header("Authorization", bearer(MAYA))
                .exchange()).hasStatus(204);
        assertThat(mvc.delete().uri("/api/v1/outreach/callbacks/{id}", callback).header("Authorization", bearer(MAYA))
                .exchange()).hasStatus(204);
        assertThat(jdbc.queryForObject("SELECT status FROM scheduled_callback WHERE callback_id = ?", String.class,
                callback)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM campaign_membership WHERE client_id = ? AND status = 'CALLBACK_HELD'""",
                Integer.class, MARCUS)).isZero();
    }
}

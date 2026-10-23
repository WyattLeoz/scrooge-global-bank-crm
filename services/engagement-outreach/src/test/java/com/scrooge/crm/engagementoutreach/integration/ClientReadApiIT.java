package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.BEN;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.NADIA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The client page's three endpoints, over HTTP with real tokens, on the demo seed. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.demo.seed-on-startup=true")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class ClientReadApiIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final UUID TAN = story(1);
    private static final UUID RAJESH = story(2);
    private static final UUID SITI = story(4);
    private static final UUID NURUL = story(7);
    private static final UUID DANIEL = story(8);
    private static final UUID BOON = story(11);
    private static final UUID BUSINESS = UUID.fromString("ca000000-0000-4000-8000-000000000002");
    private static final UUID REACTIVATION = UUID.fromString("ca000000-0000-4000-8000-000000000003");
    private static final UUID SAVINGS_BOOSTER = UUID.fromString("ca000000-0000-4000-8000-000000000004");

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;

    private static UUID story(int n) {
        return UUID.fromString("5e1e0000-0000-4000-8000-%012d".formatted(n));
    }

    private MvcTestResult get(String who, String path) {
        return mvc.get().uri("/api/v1/outreach/clients" + path).header("Authorization", bearer(who)).exchange();
    }

    // --- profile -----------------------------------------------------------------------------

    @Test
    void rajeshIsDormantWithTwoOfThreeFailuresAndLowInReactivation() {
        MvcTestResult result = get(MAYA, "/" + RAJESH);

        assertThat(result).hasStatusOk().hasHeader("Cache-Control", "no-store");
        var json = assertThat(result).bodyJson();
        json.extractingPath("$.client.displayName").isEqualTo("Rajesh Kumar");
        json.extractingPath("$.engagement.state").isEqualTo("DORMANT");
        json.extractingPath("$.engagement.failedAttemptsSinceDormant").isEqualTo(2);
        json.extractingPath("$.engagement.unreachableAfter").isEqualTo(3);
        json.extractingPath("$.campaigns[?(@.name == 'Relationship Reactivation')].status").asArray()
                .containsExactly("ELIGIBLE");
        json.extractingPath("$.campaigns[?(@.name == 'Relationship Reactivation')].priority.score").asArray()
                .containsExactly(44);
        json.extractingPath("$.campaigns[?(@.name == 'Relationship Reactivation')].priority.tier").asArray()
                .containsExactly("LOW");
        // Sales before lifecycle (spec 8.4): he also qualifies for the business cross-sell.
        json.extractingPath("$.nextBestAction.kind").isEqualTo("CAMPAIGN_CALL");
        json.extractingPath("$.nextBestAction.campaignId").isEqualTo(BUSINESS.toString());
        json.extractingPath("$.limits.contactedToday").isEqualTo(false);
    }

    @Test
    void nurulCannotBePhoned() {
        var json = assertThat(get(MAYA, "/" + NURUL)).bodyJson();

        json.extractingPath("$.channels[?(@.channel == 'PHONE')].allowed").asArray().containsExactly(false);
        json.extractingPath("$.channels[?(@.channel == 'PHONE')].reason").asArray()
                .containsExactly("On the DNC Registry");
        json.extractingPath("$.channels[?(@.allowed == true)].channel").asArray()
                .containsExactly("SMS", "EMAIL", "BRANCH");
    }

    @Test
    void limBoonHuatIsClosedAsDeceasedWithNothingToDo() {
        var json = assertThat(get(MAYA, "/" + BOON)).bodyJson();

        json.extractingPath("$.engagement.state").isEqualTo("CLOSED");
        json.extractingPath("$.engagement.closure.reason").isEqualTo("DECEASED");
        json.extractingPath("$.nextBestAction").isNull();
        json.extractingPath("$.limits.nextAllowedAt").isNull();
        json.extractingPath("$.campaigns[*].status").asArray().containsOnly("SUPPRESSED");
    }

    @Test
    void sitiHasAnOverdueCallbackFirst() {
        var json = assertThat(get(MAYA, "/" + SITI)).bodyJson();

        json.extractingPath("$.openCallback.overdue").isEqualTo(true);
        json.extractingPath("$.nextBestAction.kind").isEqualTo("CALLBACK");
    }

    @Test
    void danielCanBeContactedAgainWhenHisCooldownEnds() {
        Object cooldownUntil = jdbc.queryForObject("SELECT cooldown_until FROM engagement_state WHERE client_id = ?",
                Timestamp.class, DANIEL).toInstant().toString();

        var json = assertThat(get(MAYA, "/" + DANIEL)).bodyJson();

        json.extractingPath("$.limits.nextAllowedAt").isEqualTo(cooldownUntil);
        json.extractingPath("$.engagement.cooldownUntil").isEqualTo(cooldownUntil);
    }

    // --- access ------------------------------------------------------------------------------

    @Test
    void anotherAgentsClientLooksExactlyLikeAMissingOne() {
        MvcTestResult notMine = get(BEN, "/" + TAN);
        MvcTestResult missing = get(BEN, "/" + UUID.randomUUID());

        assertThat(notMine).hasStatus(404);
        assertThat(notMine).bodyJson().extractingPath("$.code").isEqualTo("client-not-found");
        assertThat(missing).hasStatus(404);
        assertThat(missing).bodyJson().extractingPath("$.detail").isEqualTo("No such client");
        assertThat(notMine).bodyJson().extractingPath("$.detail").isEqualTo("No such client");
        assertThat(get(BEN, "/" + TAN + "/attempts")).hasStatus(404);
        assertThat(get(BEN, "/" + TAN + "/timeline")).hasStatus(404);
    }

    @Test
    void adminsHaveNoClientAccess() {
        MvcTestResult result = get(NADIA, "/" + TAN);

        assertThat(result).hasStatus(403);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("operation-forbidden");
    }

    // --- attempts ------------------------------------------------------------------------------

    @Test
    void attemptsArePagedNewestFirst() {
        MvcTestResult result = get(MAYA, "/" + TAN + "/attempts?size=2");

        assertThat(result).hasStatusOk().hasHeader("Cache-Control", "no-store");
        var json = assertThat(result).bodyJson();
        json.extractingPath("$.page.totalElements").isEqualTo(6);
        json.extractingPath("$.page.totalPages").isEqualTo(3);
        json.extractingPath("$.page.hasNext").isEqualTo(true);
        json.extractingPath("$.page.hasPrevious").isEqualTo(false);
        json.extractingPath("$.items[0].outcome").isEqualTo("CONVERTED");
        json.extractingPath("$.items[0].campaign.name").isEqualTo("Savings Booster Q1");
        json.extractingPath("$.items[0].attemptNumberInCampaign").isEqualTo(2);
        json.extractingPath("$.items[0].priorityAtContact.score").isNotNull();
        json.extractingPath("$.items[0].backdated").isEqualTo(false);
        json.extractingPath("$.items[1].campaign").isNull();
        json.extractingPath("$.items[1].attemptNumberInCampaign").isNull();
        json.extractingPath("$.items[1].priorityAtContact").isNull();
    }

    @Test
    void attemptsCanBeFiltered() {
        assertThat(get(MAYA, "/" + TAN + "/attempts?campaignId=" + SAVINGS_BOOSTER)).bodyJson()
                .extractingPath("$.items[*].attemptNumberInCampaign").asArray().containsExactly(2, 1);
        assertThat(get(MAYA, "/" + TAN + "/attempts?outcome=NO_ANSWER")).bodyJson()
                .extractingPath("$.page.totalElements").isEqualTo(2);
        assertThat(get(MAYA, "/" + NURUL + "/attempts?channel=EMAIL")).bodyJson()
                .extractingPath("$.page.totalElements").isEqualTo(2);
        assertThat(get(MAYA, "/" + NURUL + "/attempts?channel=PHONE")).bodyJson()
                .extractingPath("$.page.totalElements").isEqualTo(0);

        Instant converted = jdbc.queryForObject("""
                SELECT occurred_at FROM contact_attempt WHERE client_id = ? AND outcome = 'CONVERTED'""",
                Timestamp.class, TAN).toInstant();
        assertThat(get(MAYA, "/" + TAN + "/attempts?from=" + converted + "&to=" + converted.plusSeconds(1))).bodyJson()
                .extractingPath("$.items[*].outcome").asArray().containsExactly("CONVERTED");
    }

    @Test
    @Transactional
    void attemptNumbersStayRightAfterABackdatedInsert() {
        Instant firstCall = jdbc.queryForObject("""
                SELECT MIN(occurred_at) FROM contact_attempt WHERE client_id = ? AND campaign_id = ?""",
                Timestamp.class, RAJESH, REACTIVATION).toInstant();
        UUID late = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO contact_attempt (attempt_id, client_id, agent_id, campaign_id, direction, channel, purpose,
                    outcome, occurred_at, recorded_at, recorded_by, idempotency_key, source)
                VALUES (?, ?, ?, ?, 'OUTBOUND', 'PHONE', 'RELATIONSHIP', 'NO_ANSWER', ?, ?, ?, ?, 'AGENT')""",
                late, RAJESH, MAYA, REACTIVATION, Timestamp.from(firstCall.minus(Duration.ofDays(5))),
                Timestamp.from(Instant.now()), MAYA, "test-" + late);

        var json = assertThat(get(MAYA, "/" + RAJESH + "/attempts?campaignId=" + REACTIVATION)).bodyJson();

        json.extractingPath("$.items[*].attemptNumberInCampaign").asArray().containsExactly(3, 2, 1);
        json.extractingPath("$.items[2].attemptId").isEqualTo(late.toString());
        json.extractingPath("$.items[2].backdated").isEqualTo(true);
        json.extractingPath("$.items[0].backdated").isEqualTo(false);
    }

    @Test
    void badPagingOrIdsAreRejected() {
        assertThat(get(MAYA, "/" + TAN + "/attempts?size=101")).hasStatus(400);
        assertThat(get(MAYA, "/" + TAN + "/attempts?size=0")).hasStatus(400);
        assertThat(get(MAYA, "/" + TAN + "/attempts?page=-1")).hasStatus(400);
        assertThat(get(MAYA, "/" + TAN + "/attempts?outcome=MAYBE")).hasStatus(400);
        assertThat(get(MAYA, "/not-a-uuid")).hasStatus(400);
    }

    // --- timeline ------------------------------------------------------------------------------

    @Test
    void timelineMergesEverythingNewestFirst() {
        var json = assertThat(get(MAYA, "/" + BOON + "/timeline")).bodyJson();

        json.extractingPath("$.page.totalElements").isEqualTo(2);
        json.extractingPath("$.items[0].type").isEqualTo("CLOSURE");
        json.extractingPath("$.items[0].title").isEqualTo("Closed: DECEASED");
        json.extractingPath("$.items[1].type").isEqualTo("ATTEMPT");
    }

    @Test
    void timelineCanBeFilteredByType() {
        assertThat(get(MAYA, "/" + BOON + "/timeline?types=ATTEMPT")).bodyJson()
                .extractingPath("$.items[*].type").asArray().containsOnly("ATTEMPT");
        assertThat(get(MAYA, "/" + SITI + "/timeline?types=CALLBACK,ATTEMPT")).bodyJson()
                .extractingPath("$.items[0].type").isEqualTo("CALLBACK");
        assertThat(get(MAYA, "/" + SITI + "/timeline?types=SECRETS")).hasStatus(400);
    }
}

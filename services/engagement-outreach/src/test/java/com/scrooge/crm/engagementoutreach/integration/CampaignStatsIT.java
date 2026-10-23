package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.BEN;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.NADIA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.stats.CampaignStatsService;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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

/** Campaign statistics (spec §14): exact numbers on a hand-built campaign, then the seed. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.demo.seed-on-startup=true")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class CampaignStatsIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    /** A small ENDED campaign whose numbers are worked out by hand below. */
    private static final UUID HAND = UUID.fromString("ca000000-0000-4000-8000-0000000000aa");
    private static final UUID FD = UUID.fromString("ca000000-0000-4000-8000-000000000001");
    private static final UUID SAVINGS_BOOSTER = UUID.fromString("ca000000-0000-4000-8000-000000000004");
    private static final UUID YOUNG_SAVERS = UUID.fromString("ca000000-0000-4000-8000-000000000005");
    private static final UUID LIM_BOON_HUAT = UUID.fromString("5e1e0000-0000-4000-8000-000000000011");

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private CampaignStatsService stats;

    /**
     * Four clients, two of Maya's (HIGH at first contact) and two of Ben's (LOW):
     * <pre>
     * c1 Maya HIGH  PHONE no answer, then PHONE converted       contacted reached interested converted (2 attempts)
     * c2 Maya HIGH  PHONE connected, logged over DAILY_LIMIT    contacted reached
     * c3 Ben  LOW   PHONE no answer twice                       contacted
     * c4 Ben  LOW   EMAIL not interested                        contacted reached
     * </pre>
     */
    @BeforeEach
    void handBuiltCampaign() {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM campaign WHERE campaign_id = ?", Integer.class, HAND) > 0) {
            return;
        }
        jdbc.update("""
                INSERT INTO campaign (campaign_id, legal_entity_id, name, kind, product, status, start_date, end_date,
                                      attempt_cap, criteria, created_by, created_at, updated_at)
                VALUES (?, 'sg', 'Hand-built', 'SALES', 'SAVINGS_ACCOUNT', 'ENDED', current_date - 30, current_date - 1,
                        3, '{"all":[{"field":"ageYears","op":"gte","value":0}]}', 'test', now(), now())""", HAND);
        List<UUID> mayas = clientsOf(MAYA);
        List<UUID> bens = clientsOf(BEN);
        member(mayas.get(0), MAYA, "CONVERTED");
        member(mayas.get(1), MAYA, "ELIGIBLE");
        member(bens.get(0), BEN, "LIMITED");
        member(bens.get(1), BEN, "DECLINED");
        attempt(mayas.get(0), MAYA, "PHONE", "NO_ANSWER", "HIGH", 5, "{}");
        attempt(mayas.get(0), MAYA, "PHONE", "CONVERTED", "HIGH", 4, "{}");
        attempt(mayas.get(1), MAYA, "PHONE", "CONNECTED", "HIGH", 5, "{DAILY_LIMIT}");
        attempt(bens.get(0), BEN, "PHONE", "NO_ANSWER", "LOW", 5, "{}");
        attempt(bens.get(0), BEN, "PHONE", "NO_ANSWER", "LOW", 3, "{}");
        attempt(bens.get(1), BEN, "EMAIL", "NOT_INTERESTED", "LOW", 5, "{}");
    }

    private List<UUID> clientsOf(String agentId) {
        return jdbc.queryForList("""
                SELECT s.client_id FROM client_profile_snapshot s JOIN engagement_state e USING (client_id)
                WHERE s.owning_agent_id = ? AND e.state <> 'CLOSED' ORDER BY s.client_id LIMIT 2""", UUID.class, agentId);
    }

    private void member(UUID clientId, String agentId, String status) {
        jdbc.update("""
                INSERT INTO campaign_membership (campaign_id, client_id, owning_agent_id, status, first_eligible_at,
                                                 evaluated_at)
                VALUES (?, ?, ?, ?, now() - interval '20 days', now())""", HAND, clientId, agentId, status);
    }

    private void attempt(UUID clientId, String agentId, String channel, String outcome, String tier, int daysAgo,
            String overrides) {
        Timestamp at = Timestamp.from(Instant.now().minus(Duration.ofDays(daysAgo)));
        jdbc.update("""
                INSERT INTO contact_attempt (attempt_id, client_id, agent_id, campaign_id, direction, channel, purpose,
                    outcome, occurred_at, recorded_at, recorded_by, priority_score_at_contact, priority_tier_at_contact,
                    rule_override_codes, idempotency_key, source)
                VALUES (?, ?, ?, ?, 'OUTBOUND', ?, 'CAMPAIGN', ?, ?, ?, ?, 50, ?, ?::varchar[], ?, 'AGENT')""",
                UUID.randomUUID(), clientId, agentId, HAND, channel, outcome, at, at, agentId, tier, overrides,
                UUID.randomUUID().toString());
    }

    private JsonNode stats(String who, UUID campaignId, String query) throws Exception {
        MvcTestResult result = mvc.get().uri("/api/v1/outreach/campaigns/" + campaignId + "/stats" + query)
                .header("Authorization", bearer(who)).exchange();
        assertThat(result).hasStatusOk().hasHeader("Cache-Control", "no-store");
        return json.readTree(result.getResponse().getContentAsString());
    }

    private static JsonNode group(JsonNode groups, String key) {
        for (JsonNode group : groups.values()) {
            if (group.get("key").stringValue().equals(key)) {
                return group;
            }
        }
        throw new AssertionError("No group " + key + " in " + groups);
    }

    @Test
    void everyNumberMatchesTheHandCount() throws Exception {
        JsonNode s = stats(NADIA, HAND, "");

        assertThat(s.get("scope").stringValue()).isEqualTo("ALL_AGENTS");
        assertThat(s.get("targeted").longValue()).isEqualTo(4);
        assertThat(s.get("eligibleNow").longValue()).isEqualTo(1);
        assertThat(s.get("contacted").longValue()).isEqualTo(4);
        assertThat(s.get("reached").longValue()).isEqualTo(3);
        assertThat(s.get("contactRate").doubleValue()).isEqualTo(0.75);
        assertThat(s.get("conversions").longValue()).isEqualTo(1);
        assertThat(s.get("conversionRate").doubleValue()).isEqualTo(0.25);
        assertThat(s.get("avgAttemptsPerConversion").doubleValue()).isEqualTo(2.0);

        assertThat(group(s.get("byTier"), "HIGH").get("contacted").longValue()).isEqualTo(2);
        assertThat(group(s.get("byTier"), "HIGH").get("conversionRate").doubleValue()).isEqualTo(0.5);
        assertThat(group(s.get("byTier"), "LOW").get("converted").longValue()).isZero();
        assertThat(group(s.get("byAgent"), MAYA).get("converted").longValue()).isEqualTo(1);
        assertThat(group(s.get("byAgent"), BEN).get("contacted").longValue()).isEqualTo(2);
        assertThat(group(s.get("byChannel"), "PHONE").get("contacted").longValue()).isEqualTo(3);
        assertThat(group(s.get("byChannel"), "EMAIL").get("contacted").longValue()).isEqualTo(1);
        assertThat(s.get("byAgeBand").size()).isPositive();

        assertThat(s.get("limits").get("limited").longValue()).isEqualTo(1);
        assertThat(s.get("limits").get("declined").longValue()).isEqualTo(1);
        assertThat(s.get("ruleOverrides").get("DAILY_LIMIT").longValue()).isEqualTo(1);
        assertThat(s.get("funnel").toString()).isEqualTo(
                "{\"targeted\":4,\"contacted\":4,\"reached\":3,\"interested\":1,\"converted\":1}");
        // LOW converted nobody, so there is no ratio to report: it is left out, not made up.
        assertThat(s.get("headline").get("highRate").doubleValue()).isEqualTo(0.5);
        assertThat(s.get("headline").get("lowRate").doubleValue()).isZero();
        assertThat(s.get("headline").get("ratio").isNull()).isTrue();
    }

    @Test
    void anAgentSeesTheSameShapeForTheirOwnWorkOnly() throws Exception {
        JsonNode s = stats(BEN, HAND, "");

        assertThat(s.get("scope").stringValue()).isEqualTo("OWN_ATTEMPTS");
        assertThat(s.get("targeted").longValue()).isEqualTo(2);
        assertThat(s.get("contacted").longValue()).isEqualTo(2);
        assertThat(s.get("conversions").longValue()).isZero();
        assertThat(s.get("byAgent").values()).extracting(g -> g.get("key").stringValue()).containsExactly(BEN);
        assertThat(s.get("ruleOverrides").size()).isZero();
    }

    @Test
    void aPeriodWithNoAttemptsHasNoRates() throws Exception {
        String before = Instant.now().minus(Duration.ofDays(10)).toString();

        JsonNode s = stats(NADIA, HAND, "?to=" + before);

        assertThat(s.get("contacted").longValue()).isZero();
        assertThat(s.get("contactRate").isNull()).isTrue();
        assertThat(s.get("avgAttemptsPerConversion").isNull()).isTrue();
        assertThat(s.get("byTier").size()).isZero();
    }

    @Test
    void savingsBoosterReportsConversionByTierFromTheData() throws Exception {
        JsonNode s = stats(NADIA, SAVINGS_BOOSTER, "");

        assertThat(s.get("contacted").longValue()).isPositive();
        assertThat(s.get("byTier").size()).isPositive();
        long byTierTotal = 0;
        for (JsonNode tier : s.get("byTier").values()) {
            byTierTotal += tier.get("contacted").longValue();
        }
        assertThat(byTierTotal).isEqualTo(s.get("contacted").longValue());
        JsonNode headline = s.get("headline");
        if (!headline.get("highRate").isNull()) {
            assertThat(headline.get("highRate").doubleValue())
                    .isEqualTo(group(s.get("byTier"), "HIGH").get("conversionRate").doubleValue());
        }
        assertThat(stats(MAYA, SAVINGS_BOOSTER, "").get("byAgent").values())
                .extracting(g -> g.get("key").stringValue()).containsOnly(MAYA);
    }

    @Test
    void refusedContactsWithClosedClientsAreCountedAndNoneAreStored() throws Exception {
        assertThat(mvc.post().uri("/api/v1/outreach/clients/{id}/attempts", LIM_BOON_HUAT)
                .header("Authorization", bearer(MAYA)).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"direction\":\"OUTBOUND\",\"channel\":\"PHONE\",\"purpose\":\"CAMPAIGN\",\"campaignId\":\""
                        + FD + "\",\"outcome\":\"CONNECTED\"}").exchange()).hasStatus(422);

        JsonNode compliance = stats(NADIA, FD, "").get("compliance");

        assertThat(compliance.get("blockedClosedContacts").longValue()).isGreaterThanOrEqualTo(1);
        assertThat(compliance.get("outboundAfterClosure").longValue()).isZero();
        assertThat(stats.outboundAfterClosure()).isZero();
    }

    @Test
    void agentsCannotSeeDraftStats() throws Exception {
        assertThat(mvc.get().uri("/api/v1/outreach/campaigns/" + YOUNG_SAVERS + "/stats")
                .header("Authorization", bearer(MAYA)).exchange()).hasStatus(404);
        assertThat(stats(NADIA, YOUNG_SAVERS, "").get("contacted").longValue()).isZero();
    }
}

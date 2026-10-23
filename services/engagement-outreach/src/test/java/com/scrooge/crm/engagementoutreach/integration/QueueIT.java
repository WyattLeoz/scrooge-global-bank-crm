package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.BEN;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.NADIA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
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

/** The agent dashboards over HTTP on the demo seed (spec §8.4, demo moment 2). */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.demo.seed-on-startup=true")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class QueueIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final UUID TAN = story(1);
    private static final UUID AHMAD = story(3);
    private static final UUID SITI = story(4);
    private static final UUID MARCUS = story(5);
    private static final UUID DANIEL = story(8);
    private static final Set<UUID> NEVER_LISTED = Set.of(story(10), story(11), story(12));  // Hafiz, Boon, Farah
    private static final UUID FD = UUID.fromString("ca000000-0000-4000-8000-000000000001");
    private static final UUID BUSINESS = UUID.fromString("ca000000-0000-4000-8000-000000000002");
    private static final UUID REACTIVATION = UUID.fromString("ca000000-0000-4000-8000-000000000003");
    private static final UUID YOUNG_SAVERS = UUID.fromString("ca000000-0000-4000-8000-000000000005");

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    private static UUID story(int n) {
        return UUID.fromString("5e1e0000-0000-4000-8000-%012d".formatted(n));
    }

    private MvcTestResult get(String who, String path) {
        return mvc.get().uri("/api/v1/outreach" + path).header("Authorization", bearer(who)).exchange();
    }

    private JsonNode body(MvcTestResult result) throws Exception {
        assertThat(result).hasStatusOk().hasHeader("Cache-Control", "no-store");
        return json.readTree(result.getResponse().getContentAsString());
    }

    private List<JsonNode> todayItems(String who) throws Exception {
        return new ArrayList<>(body(get(who, "/queue")).get("items").values());
    }

    private static UUID clientOf(JsonNode item) {
        return UUID.fromString(item.get("client").get("clientId").stringValue());
    }

    private Set<UUID> clientsOf(String agentId) {
        return new HashSet<>(jdbc.queryForList("SELECT client_id FROM client_profile_snapshot WHERE owning_agent_id = ?",
                UUID.class, agentId));
    }

    // --- Today ---------------------------------------------------------------------------------

    @Test
    void todayStartsWithSitisOverdueCallbackThenMarcus() throws Exception {
        List<JsonNode> items = todayItems(MAYA);

        assertThat(items.get(0).get("kind").stringValue()).isEqualTo("CALLBACK");
        assertThat(clientOf(items.get(0))).isEqualTo(SITI);
        assertThat(items.get(0).get("overdue").booleanValue()).isTrue();
        assertThat(items.get(0).get("whyInQueue").stringValue()).startsWith("Callback overdue since");
        assertThat(items.get(1).get("kind").stringValue()).isEqualTo("CALLBACK");
        assertThat(clientOf(items.get(1))).isEqualTo(MARCUS);
    }

    @Test
    void everyClientAppearsOnceAndCampaignItemsAreRankedByScore() throws Exception {
        List<JsonNode> items = todayItems(MAYA);
        List<UUID> clients = items.stream().map(QueueIT::clientOf).toList();
        List<Integer> scores = items.stream().filter(i -> !i.get("kind").stringValue().equals("CALLBACK"))
                .map(i -> i.get("priority").get("score").intValue()).toList();

        assertThat(clients).doesNotHaveDuplicates();
        assertThat(scores).isSortedAccordingTo((a, b) -> Integer.compare(b, a));
        assertThat(items).allSatisfy(item -> {
            assertThat(item.get("allowedChannels").size()).isPositive();
            assertThat(item.get("whyInQueue").stringValue()).isNotBlank();
        });
    }

    @Test
    void noClosedOrUnreachableClientIsListedAnywhere() throws Exception {
        assertThat(todayItems(MAYA)).allSatisfy(item -> {
            assertThat(NEVER_LISTED).doesNotContain(clientOf(item));
            assertThat(item.get("client").get("engagementState").stringValue()).isNotIn("CLOSED", "UNREACHABLE");
        });
        // Even asking for SUPPRESSED rows: Hafiz, Lim Boon Huat and Farah never appear.
        for (UUID campaign : List.of(FD, BUSINESS, REACTIVATION)) {
            JsonNode page = body(get(MAYA, "/campaigns/" + campaign + "/queue?status=SUPPRESSED&size=100"));
            assertThat(page.get("items").values()).noneMatch(item -> NEVER_LISTED.contains(clientOf(item)));
        }
    }

    @Test
    void callbacksOnlyWhenAskedForCallbacks() throws Exception {
        JsonNode callbacks = body(get(MAYA, "/queue?kind=CALLBACK"));

        assertThat(callbacks.get("items").values()).extracting(item -> item.get("kind").stringValue())
                .containsOnly("CALLBACK");
        assertThat(callbacks.get("items").values()).extracting(QueueIT::clientOf).containsExactly(SITI, MARCUS);
        assertThat(body(get(MAYA, "/queue?limit=3")).get("items").size()).isEqualTo(3);
    }

    // --- demo moment 2: Tan ------------------------------------------------------------------------

    @Test
    void tanIsListedOnceUnderTheFixedDepositAndStaysThereAfterSayingInterested() throws Exception {
        JsonNode tan = todayItems(MAYA).stream().filter(i -> clientOf(i).equals(TAN)).findFirst().orElseThrow();
        assertThat(todayItems(MAYA).stream().filter(i -> clientOf(i).equals(TAN))).hasSize(1);
        assertThat(tan.get("kind").stringValue()).isEqualTo("CAMPAIGN_CALL");
        assertThat(tan.get("campaign").get("name").stringValue()).isEqualTo("12-month Fixed Deposit Promo");
        assertThat(tan.get("whyInQueue").stringValue()).isEqualTo("12-month Fixed Deposit Promo · High priority");
        assertThat(tan.get("priority").get("score").intValue()).isEqualTo(85);
        assertThat(tan.get("alsoEligibleFor").values()).extracting(a -> a.get("name").stringValue())
                .containsExactly("Relationship Reactivation");

        assertThat(mvc.post().uri("/api/v1/outreach/clients/{id}/attempts", TAN)
                .header("Authorization", bearer(MAYA)).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"direction\":\"OUTBOUND\",\"channel\":\"PHONE\",\"purpose\":\"CAMPAIGN\",\"campaignId\":\""
                        + FD + "\",\"outcome\":\"INTERESTED\"}")
                .exchange()).hasStatus(201);

        JsonNode fdList = body(get(MAYA, "/campaigns/" + FD + "/queue"));
        JsonNode tanInFd = fdList.get("items").values().stream().filter(i -> clientOf(i).equals(TAN)).findFirst()
                .orElseThrow();
        assertThat(tanInFd.get("membershipStatus").stringValue()).isEqualTo("ELIGIBLE");
        assertThat(tanInFd.get("priority").get("score").intValue()).isEqualTo(97);
        assertThat(tanInFd.get("attemptsUsed").intValue()).isEqualTo(1);
        // Now ACTIVE, she no longer needs reactivating.
        assertThat(tanInFd.get("alsoEligibleFor").size()).isZero();
        assertThat(todayItems(MAYA).stream().filter(i -> clientOf(i).equals(TAN))).hasSize(1);
    }

    @Test
    void aCallInOneCampaignLimitsTheOthersUntilTomorrow() throws Exception {
        assertThat(mvc.post().uri("/api/v1/outreach/clients/{id}/attempts", AHMAD)
                .header("Authorization", bearer(MAYA)).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"direction\":\"OUTBOUND\",\"channel\":\"PHONE\",\"purpose\":\"CAMPAIGN\",\"campaignId\":\""
                        + FD + "\",\"outcome\":\"CONNECTED\"}")
                .exchange()).hasStatus(201);

        JsonNode limited = body(get(MAYA, "/campaigns/" + BUSINESS + "/queue?status=LIMITED"));
        JsonNode ahmad = limited.get("items").values().stream().filter(i -> clientOf(i).equals(AHMAD)).findFirst()
                .orElseThrow();
        assertThat(ahmad.get("availableFrom").stringValue()).isNotBlank();
        assertThat(body(get(MAYA, "/campaigns/" + FD + "/queue")).get("items").values())
                .extracting(QueueIT::clientOf).contains(AHMAD);
    }

    @Test
    void limitedListsShowWhenEachClientFreesUp() throws Exception {
        JsonNode limited = body(get(MAYA, "/campaigns/" + BUSINESS + "/queue?status=LIMITED"));
        JsonNode daniel = limited.get("items").values().stream().filter(i -> clientOf(i).equals(DANIEL)).findFirst()
                .orElseThrow();
        Object cooldownUntil = jdbc.queryForObject("SELECT cooldown_until FROM engagement_state WHERE client_id = ?",
                java.sql.Timestamp.class, DANIEL).toInstant().toString();

        assertThat(daniel.get("membershipStatus").stringValue()).isEqualTo("LIMITED");
        assertThat(daniel.get("availableFrom").stringValue()).isEqualTo(cooldownUntil);
    }

    // --- campaigns and summary -----------------------------------------------------------------------

    @Test
    void agentsSeeActiveCampaignsAndEndedOnesOnRequestButNeverDrafts() throws Exception {
        assertThat(body(get(MAYA, "/campaigns")).values()).extracting(c -> c.get("name").stringValue())
                .containsExactly("Business Account Cross-sell", "12-month Fixed Deposit Promo", "Relationship Reactivation");
        assertThat(body(get(MAYA, "/campaigns?includeEnded=true")).values()).extracting(c -> c.get("name").stringValue())
                .contains("Savings Booster Q1");
        assertThat(get(MAYA, "/campaigns/" + YOUNG_SAVERS)).hasStatus(404);
        assertThat(get(MAYA, "/campaigns/" + YOUNG_SAVERS + "/queue")).hasStatus(404);
    }

    @Test
    void campaignDetailRendersCriteriaAsText() throws Exception {
        JsonNode detail = body(get(MAYA, "/campaigns/" + FD));

        assertThat(detail.get("criteria").values()).extracting(JsonNode::stringValue)
                .contains("Age at least 25", "Has a Savings account", "Not yet converted to FIXED_DEPOSIT");
        assertThat(detail.get("productFit").values()).extracting(JsonNode::stringValue)
                .containsExactly("Opened with SGD 50,000+", "Client for 3+ years");
        assertThat(detail.get("campaign").get("myCounts").get("eligible").intValue()).isEqualTo(eligible(MAYA, FD));
    }

    @Test
    void summaryHasACardPerActiveCampaignAndTotals() throws Exception {
        JsonNode summary = body(get(MAYA, "/me/summary"));

        assertThat(summary.get("campaigns").size()).isEqualTo(3);
        for (JsonNode card : summary.get("campaigns").values()) {
            UUID campaignId = UUID.fromString(card.get("campaignId").stringValue());
            assertThat(card.get("myCounts").get("eligible").intValue()).isEqualTo(eligible(MAYA, campaignId));
        }
        assertThat(summary.get("totals").get("callbacksDueToday").intValue()).isGreaterThanOrEqualTo(2);
        assertThat(summary.get("totals").get("eligibleClients").intValue()).isPositive();
    }

    private int eligible(String agentId, UUID campaignId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM campaign_membership m JOIN engagement_state e USING (client_id)
                WHERE m.owning_agent_id = ? AND m.campaign_id = ? AND m.status = 'ELIGIBLE'
                  AND e.state NOT IN ('CLOSED', 'UNREACHABLE')""", Integer.class, agentId, campaignId);
    }

    // --- access ---------------------------------------------------------------------------------------

    @Test
    void benSeesOnlyHisOwnClients() throws Exception {
        Set<UUID> bens = clientsOf(BEN);

        assertThat(todayItems(BEN)).isNotEmpty().allSatisfy(item -> assertThat(bens).contains(clientOf(item)));
        for (UUID campaign : List.of(FD, BUSINESS, REACTIVATION)) {
            assertThat(body(get(BEN, "/campaigns/" + campaign + "/queue?size=100")).get("items").values())
                    .allSatisfy(item -> assertThat(bens).contains(clientOf(item)));
        }
    }

    @Test
    void badParametersAndAdminsAreRefused() {
        assertThat(get(MAYA, "/queue?limit=101")).hasStatus(400);
        assertThat(get(MAYA, "/queue?kind=EVERYTHING")).hasStatus(400);
        assertThat(get(MAYA, "/campaigns/" + FD + "/queue?status=BOGUS")).hasStatus(400);
        assertThat(get(NADIA, "/queue")).hasStatus(403);
        assertThat(get(NADIA, "/me/summary")).hasStatus(403);
    }
}

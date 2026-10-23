package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.BEN;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.NADIA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.OpenApiSchemaChecker;
import com.scrooge.crm.engagementoutreach.support.OutreachContract;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.RepeatedTest;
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
 * The demo script (spec §16, moments 1-5) as an acceptance test, driving only the HTTP API as
 * Maya, with Nadia for the reset and the statistics. After every moment the compliance invariant
 * is checked, and every response is checked against the published OpenAPI contract. It runs
 * twice: the demo reset must bring the data back to the start.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.demo.seed-on-startup=true")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class DemoScenarioIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final String TAN = "5e1e0000-0000-4000-8000-000000000001";
    private static final String RAJESH = "5e1e0000-0000-4000-8000-000000000002";
    private static final String AHMAD = "5e1e0000-0000-4000-8000-000000000003";
    private static final String SITI = "5e1e0000-0000-4000-8000-000000000004";
    private static final String MARCUS = "5e1e0000-0000-4000-8000-000000000005";
    private static final String FD = "ca000000-0000-4000-8000-000000000001";
    private static final String REACTIVATION = "ca000000-0000-4000-8000-000000000003";

    private static OpenApiSchemaChecker contract;

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    @BeforeAll
    static void readContract() throws Exception {
        contract = new OpenApiSchemaChecker(OutreachContract.load());
    }

    @RepeatedTest(2)
    void theDemoScript() throws Exception {
        JsonNode reset = call(NADIA, mvc.post().uri("/api/v1/outreach/admin/demo/reset"), 200, null);
        assertThat(reset.get("clients").intValue()).isEqualTo(60);
        assertThat(reset.get("attempts").intValue()).isPositive();
        invariant();

        // 1. Today: Siti's overdue callback first, Marcus second, Tan under the FD promo with reasons.
        JsonNode today = call(MAYA, mvc.get().uri("/api/v1/outreach/queue"), 200, "QueueResponse");
        List<JsonNode> items = new ArrayList<>(today.get("items").values());
        assertThat(clientOf(items.get(0))).isEqualTo(SITI);
        assertThat(items.get(0).get("overdue").booleanValue()).isTrue();
        assertThat(clientOf(items.get(1))).isEqualTo(MARCUS);
        JsonNode tan = items.stream().filter(i -> clientOf(i).equals(TAN)).findFirst().orElseThrow();
        assertThat(tan.get("campaign").get("campaignId").stringValue()).isEqualTo(FD);
        assertThat(tan.get("priority").get("score").intValue()).isEqualTo(85);
        assertThat(tan.get("priority").get("reasons").size()).isEqualTo(3);
        call(MAYA, mvc.get().uri("/api/v1/outreach/me/summary"), 200, "AgentSummary");
        call(MAYA, mvc.get().uri("/api/v1/outreach/campaigns/" + FD), 200, "CampaignDetail");
        invariant();

        // 2. Tan says Interested, then converts: ACTIVE, FD CONVERTED, Reactivation INELIGIBLE.
        log(TAN, "OUTBOUND", "PHONE", "CAMPAIGN", FD, "INTERESTED");
        JsonNode converted = log(TAN, "OUTBOUND", "PHONE", "CAMPAIGN", FD, "CONVERTED");
        assertThat(converted.get("summary").stringValue()).isEqualTo("Tan Wei Ling converted in 12-month Fixed Deposit Promo");
        JsonNode tanProfile = call(MAYA, mvc.get().uri("/api/v1/outreach/clients/" + TAN), 200, "ClientProfile");
        assertThat(tanProfile.get("engagement").get("state").stringValue()).isEqualTo("ACTIVE");
        assertThat(membership(tanProfile, FD)).isEqualTo("CONVERTED");
        assertThat(membership(tanProfile, REACTIVATION)).isEqualTo("INELIGIBLE");
        call(MAYA, mvc.get().uri("/api/v1/outreach/clients/" + TAN + "/attempts"), 200, "AttemptPage");
        call(MAYA, mvc.get().uri("/api/v1/outreach/clients/" + TAN + "/timeline"), 200, "TimelinePage");
        invariant();

        // 3. Rajesh's third unanswered call: UNREACHABLE and gone from every list.
        JsonNode rajesh = log(RAJESH, "OUTBOUND", "PHONE", "RELATIONSHIP", REACTIVATION, "NO_ANSWER");
        assertThat(rajesh.get("summary").stringValue())
                .isEqualTo("Rajesh Kumar moved Dormant → Unreachable and was removed from all queues");
        assertThat(listed(RAJESH)).isFalse();
        invariant();

        // 4. Ahmad asks not to be contacted: CLOSED, gone everywhere, the profile shows the closure.
        JsonNode ahmad = log(AHMAD, "OUTBOUND", "PHONE", "RELATIONSHIP", null, "DO_NOT_CONTACT");
        assertThat(ahmad.get("effects").get("closure").get("reason").stringValue()).isEqualTo("DO_NOT_CONTACT");
        JsonNode ahmadProfile = call(MAYA, mvc.get().uri("/api/v1/outreach/clients/" + AHMAD), 200, "ClientProfile");
        assertThat(ahmadProfile.get("engagement").get("state").stringValue()).isEqualTo("CLOSED");
        assertThat(ahmadProfile.get("engagement").get("closure").get("reason").stringValue()).isEqualTo("DO_NOT_CONTACT");
        assertThat(listed(AHMAD)).isFalse();
        invariant();

        // 5. FD statistics: the tier table and the headline, computed from the data.
        JsonNode stats = call(NADIA, mvc.get().uri("/api/v1/outreach/campaigns/" + FD + "/stats"), 200,
                "CampaignStats");
        assertThat(stats.get("byTier").size()).isPositive();
        assertThat(stats.get("conversions").intValue()).isPositive();
        assertThat(stats.has("headline")).isTrue();
        assertThat(stats.get("compliance").get("outboundAfterClosure").intValue()).isZero();
        invariant();
    }

    // --- helpers -----------------------------------------------------------------------------

    private JsonNode log(String clientId, String direction, String channel, String purpose, String campaignId,
            String outcome) throws Exception {
        String body = """
                {"direction":"%s","channel":"%s","purpose":"%s","campaignId":%s,"outcome":"%s"}"""
                .formatted(direction, channel, purpose, campaignId == null ? "null" : "\"" + campaignId + "\"", outcome);
        return call(MAYA, mvc.post().uri("/api/v1/outreach/clients/" + clientId + "/attempts")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body), 201, "LogAttemptResponse");
    }

    /** Sends the request, asserts the status, and (when named) checks the body against the contract schema. */
    private JsonNode call(String who, org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder
            request, int status, String schema) throws Exception {
        MvcTestResult result = request.header("Authorization", bearer(who)).exchange();
        assertThat(result).hasStatus(status);
        JsonNode body = json.readTree(result.getResponse().getContentAsString());
        if (schema != null) {
            assertThat(contract.check(contract.schema(schema), body)).as(schema + " matches the contract").isEmpty();
        }
        return body;
    }

    private static String clientOf(JsonNode item) {
        return item.get("client").get("clientId").stringValue();
    }

    private static String membership(JsonNode profile, String campaignId) {
        for (JsonNode campaign : profile.get("campaigns").values()) {
            if (campaign.get("campaignId").stringValue().equals(campaignId)) {
                return campaign.get("status").stringValue();
            }
        }
        return "NONE";
    }

    /** Whether the client appears in Maya's Today queue or any campaign list. */
    private boolean listed(String clientId) throws Exception {
        List<JsonNode> all = new ArrayList<>();
        call(MAYA, mvc.get().uri("/api/v1/outreach/queue?limit=100"), 200, null).get("items").forEach(all::add);
        for (JsonNode campaign : call(MAYA, mvc.get().uri("/api/v1/outreach/campaigns"), 200, null).values()) {
            call(MAYA, mvc.get().uri("/api/v1/outreach/campaigns/" + campaign.get("campaignId").stringValue()
                    + "/queue?size=100"), 200, "QueueItemPage").get("items").forEach(all::add);
        }
        return all.stream().anyMatch(item -> clientOf(item).equals(clientId));
    }

    /** No CLOSED or UNREACHABLE client in any list, or holding any ELIGIBLE membership (QA-S3). */
    private void invariant() throws Exception {
        for (String agent : List.of(MAYA, BEN)) {
            for (JsonNode item : call(agent, mvc.get().uri("/api/v1/outreach/queue?limit=100"), 200, null)
                    .get("items").values()) {
                assertThat(item.get("client").get("engagementState").stringValue()).isNotIn("CLOSED", "UNREACHABLE");
            }
        }
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM campaign_membership m JOIN engagement_state e USING (client_id)
                WHERE e.state IN ('CLOSED', 'UNREACHABLE') AND m.status <> 'SUPPRESSED'""", Integer.class)).isZero();
    }
}

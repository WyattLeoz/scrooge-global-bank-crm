package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.NADIA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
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

/** Admin campaign management, preview and closures (spec §10 admin, FR-7, FR-9) on the demo seed. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.demo.seed-on-startup=true")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class CampaignAdminIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final ZoneId SGT = ZoneId.of("Asia/Singapore");
    private static final UUID VINCENT = UUID.fromString("5e1e0000-0000-4000-8000-000000000006");
    private static final UUID FARAH = UUID.fromString("5e1e0000-0000-4000-8000-000000000012");
    private static final UUID REACTIVATION = UUID.fromString("ca000000-0000-4000-8000-000000000003");

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    private JsonNode body(MvcTestResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    private MvcTestResult post(String who, String path, String body, String idempotencyKey) {
        var request = mvc.post().uri("/api/v1/outreach" + path).header("Authorization", bearer(who))
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (idempotencyKey != null) {
            request = request.header("Idempotency-Key", idempotencyKey);
        }
        return request.exchange();
    }

    private MvcTestResult get(String who, String path) {
        return mvc.get().uri("/api/v1/outreach" + path).header("Authorization", bearer(who)).exchange();
    }

    /** A sales campaign running from today for 60 days. */
    private static String campaign(String name, String criteria) {
        LocalDate today = LocalDate.now(SGT);
        return """
                {"name":"%s","kind":"SALES","product":"CHECKING_ACCOUNT","startDate":"%s","endDate":"%s",
                 "attemptCap":3,"criteria":%s,"productFit":[]}""".formatted(name, today, today.plusDays(60), criteria);
    }

    private static final String NO_CHECKING_YET = """
            {"all":[{"field":"ageYears","op":"gte","value":25},
                    {"field":"accountTypes","op":"excludes","value":"Checking"}]}""";

    private UUID create(String name, String criteria) throws Exception {
        MvcTestResult created = post(NADIA, "/campaigns", campaign(name, criteria), UUID.randomUUID().toString());
        assertThat(created).hasStatus(201);
        return UUID.fromString(body(created).get("campaignId").stringValue());
    }

    private List<String> mayasCampaignIds() throws Exception {
        List<String> ids = new ArrayList<>();
        body(get(MAYA, "/campaigns")).values().forEach(c -> ids.add(c.get("campaignId").stringValue()));
        return ids;
    }

    // --- lifecycle ------------------------------------------------------------------------------

    @Test
    void aCampaignGoesFromDraftToActiveToEndedAndAgentsSeeItOnlyWhileActive() throws Exception {
        String key = UUID.randomUUID().toString();
        MvcTestResult created = post(NADIA, "/campaigns", campaign("Premium Checking", NO_CHECKING_YET), key);
        assertThat(created).hasStatus(201);
        JsonNode draft = body(created);
        String id = draft.get("campaignId").stringValue();
        assertThat(draft.get("status").stringValue()).isEqualTo("DRAFT");
        assertThat(draft.get("recordVersion").longValue()).isZero();

        // A retry with the same key returns the same campaign.
        MvcTestResult retried = post(NADIA, "/campaigns", campaign("Premium Checking", NO_CHECKING_YET), key);
        assertThat(retried).hasStatus(200);
        assertThat(body(retried).get("campaignId").stringValue()).isEqualTo(id);

        assertThat(mayasCampaignIds()).doesNotContain(id);
        assertThat(get(MAYA, "/campaigns/" + id)).hasStatus(404);

        MvcTestResult activated = post(NADIA, "/campaigns/" + id + "/activate", "", null);
        assertThat(activated).hasStatusOk();
        assertThat(body(activated).get("status").stringValue()).isEqualTo("ACTIVE");
        assertThat(body(activated).get("membershipCounts").get("ELIGIBLE").intValue()).isPositive();
        assertThat(mayasCampaignIds()).contains(id);
        assertThat(body(get(MAYA, "/campaigns/" + id + "/queue")).get("items").size()).isPositive();
        assertThat(post(NADIA, "/campaigns/" + id + "/activate", "", null)).hasStatusOk();   // no-op

        assertThat(body(post(NADIA, "/campaigns/" + id + "/pause", "", null)).get("status").stringValue())
                .isEqualTo("PAUSED");
        assertThat(mayasCampaignIds()).doesNotContain(id);
        assertThat(body(get(MAYA, "/queue")).get("items").values())
                .noneMatch(item -> item.hasNonNull("campaign") && item.get("campaign").get("campaignId").stringValue()
                        .equals(id));

        assertThat(body(post(NADIA, "/campaigns/" + id + "/end", "", null)).get("status").stringValue())
                .isEqualTo("ENDED");
        MvcTestResult reactivated = post(NADIA, "/campaigns/" + id + "/activate", "", null);
        assertThat(reactivated).hasStatus(409);
        assertThat(body(reactivated).get("code").stringValue()).isEqualTo("illegal-transition");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM domain_event WHERE event_type = 'CAMPAIGN_CHANGED' AND payload->>'campaignId' = ?""",
                Integer.class, id)).isEqualTo(4);   // created, activated, paused, ended (no-ops and refusals publish nothing)
    }

    @Test
    void editsNeedTheCurrentVersionAndRecomputeAnActiveCampaign() throws Exception {
        UUID id = create("Checking for Everyone", NO_CHECKING_YET);
        assertThat(post(NADIA, "/campaigns/" + id + "/activate", "", null)).hasStatusOk();
        long version = body(get(NADIA, "/admin/campaigns/" + id)).get("recordVersion").longValue();
        assertThat(version).isPositive();

        String stale = campaign("Renamed", NO_CHECKING_YET).replace("\"productFit\":[]",
                "\"productFit\":[],\"recordVersion\":0");
        MvcTestResult conflict = mvc.put().uri("/api/v1/outreach/campaigns/" + id).header("Authorization", bearer(NADIA))
                .contentType(MediaType.APPLICATION_JSON).content(stale).exchange();
        assertThat(conflict).hasStatus(409);
        assertThat(body(conflict).get("code").stringValue()).isEqualTo("stale-version");

        String nobody = campaign("Nobody Qualifies", "{\"all\":[{\"field\":\"ageYears\",\"op\":\"gte\",\"value\":200}]}")
                .replace("\"productFit\":[]", "\"productFit\":[],\"recordVersion\":" + version);
        MvcTestResult edited = mvc.put().uri("/api/v1/outreach/campaigns/" + id).header("Authorization", bearer(NADIA))
                .contentType(MediaType.APPLICATION_JSON).content(nobody).exchange();

        assertThat(edited).hasStatusOk();
        assertThat(body(edited).get("name").stringValue()).isEqualTo("Nobody Qualifies");
        assertThat(body(edited).get("membershipCounts").has("ELIGIBLE")).isFalse();
        assertThat(body(get(MAYA, "/campaigns/" + id + "/queue")).get("items").size()).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT payload->'fields'->'name'->>'after' FROM domain_event
                WHERE event_type = 'CAMPAIGN_CHANGED' AND payload->>'change' = 'UPDATED' AND payload->>'campaignId' = ?""",
                String.class, id.toString())).isEqualTo("Nobody Qualifies");
    }

    @Test
    void badDefinitionsAreRefusedWithAPointerOrTheFields() throws Exception {
        MvcTestResult gender = post(NADIA, "/campaigns",
                campaign("Targeted", "{\"all\":[{\"field\":\"gender\",\"op\":\"in\",\"value\":[\"F\"]}]}"),
                UUID.randomUUID().toString());
        assertThat(gender).hasStatus(400);
        assertThat(body(gender).get("code").stringValue()).isEqualTo("invalid-criteria");
        assertThat(body(gender).get("pointer").stringValue()).isEqualTo("/criteria/all/0/field");

        MvcTestResult badFit = post(NADIA, "/campaigns", campaign("Fit", NO_CHECKING_YET)
                .replace("\"productFit\":[]", "\"productFit\":[{\"condition\":{\"field\":\"ageYears\",\"op\":\"gte\",\"value\":1}}]"),
                UUID.randomUUID().toString());
        assertThat(badFit).hasStatus(400);
        assertThat(body(badFit).get("pointer").stringValue()).isEqualTo("/productFit/0/label");

        MvcTestResult noProduct = post(NADIA, "/campaigns", campaign("No Product", NO_CHECKING_YET)
                .replace("\"product\":\"CHECKING_ACCOUNT\",", ""), UUID.randomUUID().toString());
        assertThat(noProduct).hasStatus(422);
        assertThat(body(noProduct).get("fields").get(0).get("field").stringValue()).isEqualTo("product");

        assertThat(post(NADIA, "/campaigns", campaign("", NO_CHECKING_YET), UUID.randomUUID().toString()))
                .hasStatus(400);
    }

    @Test
    void campaignWritesAreAdminOnlyAndAgentListsAreAgentOnly() {
        String draft = campaign("Nope", NO_CHECKING_YET);

        assertThat(post(MAYA, "/campaigns", draft, UUID.randomUUID().toString())).hasStatus(403);
        assertThat(post(MAYA, "/campaigns/preview", "{\"kind\":\"SALES\",\"criteria\":" + NO_CHECKING_YET + "}", null))
                .hasStatus(403);
        assertThat(get(MAYA, "/admin/campaigns")).hasStatus(403);
        assertThat(post(MAYA, "/clients/" + VINCENT + "/closures", "{\"reason\":\"DECEASED\"}",
                UUID.randomUUID().toString())).hasStatus(403);
        assertThat(get(NADIA, "/queue")).hasStatus(403);
        assertThat(get(NADIA, "/clients/" + VINCENT)).hasStatus(403);
    }

    // --- preview --------------------------------------------------------------------------------

    @Test
    void previewOfYoungSaversReturnsCountsAndNoClients() throws Exception {
        MvcTestResult result = post(NADIA, "/campaigns/preview", """
                {"kind":"SALES","product":"SAVINGS_ACCOUNT","criteria":{"all":[
                   {"field":"ageYears","op":"between","value":[21,30]},
                   {"field":"accountTypes","op":"excludes","value":"Savings"}]}}""", null);

        assertThat(result).hasStatusOk().hasHeader("Cache-Control", "no-store");
        JsonNode preview = body(result);
        int matching = preview.get("matching").intValue();
        assertThat(preview.get("evaluated").intValue()).isGreaterThan(matching);
        assertThat(sum(preview.get("byState"))).isEqualTo(matching);
        assertThat(sum(preview.get("byAgent"))).isEqualTo(matching);
        assertThat(sum(preview.get("byTier"))).isEqualTo(matching);
        assertThat(preview.get("topExcludingCondition").get("condition").stringValue()).isNotBlank();
        String text = result.getResponse().getContentAsString();
        assertThat(text).doesNotContain("5e1e0000", "Tan Wei Ling", "displayName", "clientId");
    }

    private static int sum(JsonNode counts) {
        int total = 0;
        for (JsonNode value : counts.values()) {
            total += value.intValue();
        }
        return total;
    }

    // --- closures -------------------------------------------------------------------------------

    @Test
    void closingAClientRemovesThemEverywhereAndReopeningBringsThemBack() throws Exception {
        String key = UUID.randomUUID().toString();
        MvcTestResult closed = post(NADIA, "/clients/" + VINCENT + "/closures", "{\"reason\":\"ACCOUNT_CLOSED\"}", key);
        assertThat(closed).hasStatus(201);
        String closureId = body(closed).get("closureId").stringValue();

        assertThat(state(VINCENT)).isEqualTo("CLOSED");
        assertThat(reactivation(VINCENT)).isEqualTo("SUPPRESSED");
        assertThat(body(get(MAYA, "/queue")).get("items").values())
                .noneMatch(item -> item.get("client").get("clientId").stringValue().equals(VINCENT.toString()));
        assertThat(post(NADIA, "/clients/" + VINCENT + "/closures", "{\"reason\":\"ACCOUNT_CLOSED\"}", key))
                .hasStatus(200);
        assertThat(post(NADIA, "/clients/" + VINCENT + "/closures", "{\"reason\":\"DECEASED\"}",
                UUID.randomUUID().toString())).hasStatus(409);

        MvcTestResult reopened = post(NADIA, "/clients/" + VINCENT + "/closures/" + closureId + "/reopen",
                "{\"reason\":\"Closed by mistake: the accounts are still open\"}", null);
        assertThat(reopened).hasStatusOk();
        assertThat(state(VINCENT)).isEqualTo("DORMANT");
        assertThat(reactivation(VINCENT)).isEqualTo("ELIGIBLE");
        assertThat(jdbc.queryForObject("""
                SELECT reason_code FROM engagement_transition WHERE client_id = ? ORDER BY occurred_at DESC LIMIT 1""",
                String.class, VINCENT)).isEqualTo("ADMIN_REOPENED");
        assertThat(jdbc.queryForList("SELECT event_type FROM domain_event WHERE client_id = ? ORDER BY occurred_at",
                String.class, VINCENT)).contains("CLIENT_OUTREACH_CLOSED", "CLIENT_OUTREACH_REOPENED");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM domain_event WHERE client_id = ? AND payload::text LIKE '%mistake%'""",
                Integer.class, VINCENT)).isZero();
        assertThat(post(NADIA, "/clients/" + VINCENT + "/closures/" + closureId + "/reopen",
                "{\"reason\":\"again\"}", null)).hasStatusOk();   // no-op
    }

    @Test
    void reopeningADoNotContactNeedsTheClientsConsent() throws Exception {
        String closureId = jdbc.queryForObject("SELECT closure_id::text FROM client_closure WHERE client_id = ?",
                String.class, FARAH);

        MvcTestResult noConsent = post(NADIA, "/clients/" + FARAH + "/closures/" + closureId + "/reopen",
                "{\"reason\":\"Agent made a mistake\"}", null);
        assertThat(noConsent).hasStatus(422);
        assertThat(state(FARAH)).isEqualTo("CLOSED");

        assertThat(post(NADIA, "/clients/" + FARAH + "/closures/" + closureId + "/reopen",
                "{\"reason\":\"Client gave written consent to be contacted again\"}", null)).hasStatusOk();
        assertThat(state(FARAH)).isNotEqualTo("CLOSED");
    }

    @Test
    void closuresNeedAKnownClientAndAnAdminReason() {
        assertThat(post(NADIA, "/clients/" + UUID.randomUUID() + "/closures", "{\"reason\":\"DECEASED\"}",
                UUID.randomUUID().toString())).hasStatus(404);
        assertThat(post(NADIA, "/clients/" + VINCENT + "/closures", "{\"reason\":\"DO_NOT_CONTACT\"}",
                UUID.randomUUID().toString())).hasStatus(422);
        assertThat(post(NADIA, "/clients/" + VINCENT + "/closures/" + UUID.randomUUID() + "/reopen",
                "{\"reason\":\"x\"}", null)).hasStatus(404);
    }

    private String state(UUID clientId) {
        return jdbc.queryForObject("SELECT state FROM engagement_state WHERE client_id = ?", String.class, clientId);
    }

    private String reactivation(UUID clientId) {
        return jdbc.queryForObject("SELECT status FROM campaign_membership WHERE campaign_id = ? AND client_id = ?",
                String.class, REACTIVATION, clientId);
    }
}

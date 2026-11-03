package com.scrooge.crm.engagementoutreach.integration;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.NADIA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.OpenApiSchemaChecker;
import com.scrooge.crm.engagementoutreach.support.OutreachContract;
import com.scrooge.crm.engagementoutreach.support.Postgres17;
import com.scrooge.crm.engagementoutreach.support.StubServer;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code GET /api/v1/follow-ups} in integrated mode against stub Client Management and Smart Case Desk: the board is merged
 * here from their answers and this service's own callbacks, each read with the Agent's own token, and a source that is
 * down is named while the rest is still shown. The old per-source path keeps working.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.mode=integrated")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class FollowUpsIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final StubServer STUB = startStub();
    private static final ZoneId SINGAPORE = ZoneId.of("Asia/Singapore");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static OpenApiSchemaChecker contract;

    @Autowired
    private MockMvcTester mvc;

    private final UUID client = UUID.randomUUID();
    private final LocalDate today = LocalDate.now(SINGAPORE);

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

    @BeforeAll
    static void readContract() throws IOException {
        contract = new OpenApiSchemaChecker(OutreachContract.load());
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @BeforeEach
    void dependencies() {
        IntegrationFixtures.grantsAgents(STUB);
        IntegrationFixtures.allowsEverything(STUB);
        // A birthday today, a note due today, and a case completed three days ago.
        STUB.answer("/api/v1/clients", 200, """
                {"items":[{"clientId":"%s","firstName":"Amelia","lastName":"Tan","dateOfBirth":"%s","lifecycle":"ACTIVE",
                  "createdAt":"2024-03-01T02:00:00Z"}],"page":{"hasNext":false}}""".formatted(client, today.minusYears(40)));
        STUB.answer("/api/v1/clients/reminders", 200, """
                {"notes":[{"noteId":"%s","clientId":"%s","clientName":"Amelia Tan","body":"Ask how Rachel's wedding plans are going",
                  "remindOn":"%s"}],"states":[]}""".formatted(UUID.randomUUID(), client, today));
        STUB.answer("/api/v1/cases/by-client", 200, """
                {"open":[{"caseNumber":"CASE-2026-0050","clientRef":"%s","clientName":"Amelia Tan","category":"CHANGE_OF_DETAILS",
                  "status":"IN_REVIEW","dueAt":null,"deadline":null}],
                 "completed":[{"caseNumber":"CASE-2026-0042","clientRef":"%s","clientName":"Amelia Tan",
                  "category":"TRANSACTION_DISPUTE","completedAt":"%s","handedOver":false}]}""".formatted(client, client,
                today.minusDays(3).atTime(10, 0).atZone(SINGAPORE).toInstant()));
    }

    private JsonNode board() throws Exception {
        return board(bearer(MAYA));
    }

    private JsonNode board(String maya) throws Exception {
        MvcTestResult result = mvc.get().uri("/api/v1/follow-ups").header("Authorization", maya).exchange();
        assertThat(result).hasStatusOk();
        JsonNode body = JSON.readTree(result.getResponse().getContentAsString());
        assertThat(contract.check(contract.responseSchema("/follow-ups", "get", 200, "application/json"), body))
                .as("the answer matches the contract").isEmpty();
        return body;
    }

    private static List<String> kinds(JsonNode body) {
        List<String> kinds = new ArrayList<>();
        body.get("items").values().forEach(item -> item.get("reasons").values().forEach(r -> kinds.add(r.get("kind").stringValue())));
        return kinds;
    }

    @Test
    void mergesClientMemoryCasesAndCallbacksForTheAgentWithTheirOwnToken() throws Exception {
        Instant callbackAt = Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MINUTES);
        assertThat(mvc.post().uri("/api/v1/outreach/clients/{id}/attempts", client)
                .header("Authorization", bearer(MAYA))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"direction":"OUTBOUND","channel":"PHONE","purpose":"RELATIONSHIP","outcome":"CALLBACK_REQUESTED",
                         "callbackAt":"%s"}""".formatted(callbackAt))
                .exchange()).hasStatus(201);
        int clientReads = STUB.authorizations("/api/v1/clients").size();

        String maya = bearer(MAYA);
        JsonNode body = board(maya);

        assertThat(body.get("unavailable").values()).isEmpty();
        assertThat(body.get("today").stringValue()).isEqualTo(today.toString());
        JsonNode amelia = body.get("items").get(0);
        assertThat(amelia.get("clientId").stringValue()).isEqualTo(client.toString());
        assertThat(amelia.get("clientName").stringValue()).isEqualTo("Amelia Tan");
        assertThat(amelia.get("column").stringValue()).isEqualTo("TODAY");
        assertThat(kinds(body)).containsExactlyInAnyOrder("BIRTHDAY", "NOTE", "CASE_FIXED", "CALLBACK");
        assertThat(amelia.get("openCases").get(0).get("caseNumber").stringValue()).isEqualTo("CASE-2026-0050");
        assertThat(STUB.authorizations("/api/v1/clients").subList(clientReads, STUB.authorizations("/api/v1/clients").size()))
                .containsOnly(maya);
        assertThat(STUB.authorizations("/api/v1/cases/by-client")).last().isEqualTo(maya);
    }

    @Test
    void withTheCaseServiceDownTheRestIsShownAndCasesAreNamedMissing() throws Exception {
        STUB.answer("/api/v1/cases/by-client", 503, "{}");

        JsonNode body = board();

        assertThat(body.get("unavailable").values()).extracting(JsonNode::stringValue).containsExactly("CASES");
        assertThat(kinds(body)).contains("BIRTHDAY", "NOTE").doesNotContain("CASE_FIXED");
        assertThat(body.get("openCases").values()).isEmpty();
    }

    @Test
    void withClientManagementDownOnlyCallbacksCouldShowAndBothItsSourcesAreNamed() throws Exception {
        STUB.answer("/api/v1/clients", 500, "{}");
        STUB.answer("/api/v1/clients/reminders", 500, "{}");

        JsonNode body = board();

        assertThat(body.get("unavailable").values()).extracting(JsonNode::stringValue).containsExactly("CLIENTS", "REMINDERS");
        assertThat(kinds(body)).doesNotContain("BIRTHDAY", "NOTE", "CASE_FIXED");
    }

    @Test
    void onlyAgentsHaveABoardAndTheOldQueuePathStillWorks() {
        STUB.answer(IntegrationFixtures.CHECKS, 200, """
                {"granted":true,"userId":"%s","role":"ADMIN","accountStatus":"ACTIVE","denialReason":null,
                 "checkedAt":"2026-10-13T02:00:00Z"}""".formatted(NADIA));
        assertThat(mvc.get().uri("/api/v1/follow-ups").header("Authorization", bearer(NADIA))).hasStatus(403);

        IntegrationFixtures.grantsAgents(STUB);
        assertThat(mvc.get().uri("/api/v1/outreach/queue").header("Authorization", bearer(MAYA))).hasStatusOk();
    }
}

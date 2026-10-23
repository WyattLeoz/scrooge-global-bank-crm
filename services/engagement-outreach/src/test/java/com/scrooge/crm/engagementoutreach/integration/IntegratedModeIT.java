package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.StubServer;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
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

/**
 * Integrated mode end to end against stub User Management and Client Management: every request
 * is authorized by User Management and every write needs Client Management's RECORD_OUTREACH
 * decision. When either cannot answer, the service fails closed with a 503 and serves no data.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.mode=integrated")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class IntegratedModeIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final StubServer STUB = startStub();
    private static final String CHECKS = "/internal/v1/authorization-checks";
    private static final String DECISIONS = "/internal/v1/client-access-decisions";
    private static final UUID CLIENT = UUID.fromString("1e700000-0000-4000-8000-000000000001");

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired private com.scrooge.crm.engagementoutreach.infrastructure.snapshot.SnapshotCheckpoints checkpoints;
    @Autowired private com.scrooge.crm.engagementoutreach.infrastructure.snapshot.SnapshotPublisher publisher;
    private static StubServer startStub() {
        try {
            return new StubServer();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void integration(DynamicPropertyRegistry registry) {
        var settings = IntegrationFixtures.propertiesFor(STUB);
        registry.add("crm.outreach.integration.user-management-base-url", settings::userManagementBaseUrl);
        registry.add("crm.outreach.integration.client-management-base-url", settings::clientManagementBaseUrl);
        registry.add("crm.outreach.integration.token-uri", settings::tokenUri);
        registry.add("crm.outreach.integration.client-id", settings::clientId);
        registry.add("crm.outreach.integration.client-secret", settings::clientSecret);
        registry.add("crm.outreach.integration.legal-entity-id", settings::legalEntityId);
        registry.add("crm.outreach.integration.audit-key-id", settings::auditKeyId);
        registry.add("crm.outreach.integration.audit-key", settings::auditKey);
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @BeforeEach
    void client() {
        // Integrated mode never seeds: the client arrives as a synced snapshot.
        jdbc.update("""
                INSERT INTO client_profile_snapshot (client_id, legal_entity_id, owning_agent_id, display_name,
                    date_of_birth, relationship_start, client_lifecycle, verification_status, account_types,
                    active_account_count, total_initial_deposit, source, synced_at)
                VALUES (?, 'sg', ?, 'Lim Integrated', DATE '1980-01-01', DATE '2020-01-01', 'ACTIVE', 'APPROVED',
                    '{Savings}', 1, 1000, 'SYNC', now())
                ON CONFLICT (client_id) DO NOTHING""", CLIENT, MAYA);
        jdbc.update("""
                INSERT INTO engagement_state (client_id, state, state_since, last_activity_at, computed_at)
                VALUES (?, 'ACTIVE', now(), now(), now())
                ON CONFLICT (client_id) DO NOTHING""", CLIENT);
        var now = java.time.Instant.now();
        var manifest = new com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed.Manifest(1, UUID.randomUUID(), "sg", now, now.plusSeconds(86400), 1);
        var run = checkpoints.acceptManifest(checkpoints.startOrResume("sg", "outreach-machine-test", now), manifest, now);
        var facts = new com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed.Facts(CLIENT,"sg",MAYA,"Lim Integrated",java.time.LocalDate.of(1980,1,1),java.time.LocalDate.of(2020,1,1),"ACTIVE","APPROVED",java.util.List.of("Savings"),1,"1000.0000");
        run = checkpoints.stage(run,new com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed.Page(1,manifest.snapshotId(),"sg",now,manifest.expiresAt(),1,java.util.List.of(facts),null),100,now);
        publisher.publish(run.id());
        grantsMaya();
    }

    private static void grantsMaya() {
        STUB.answer(CHECKS, 200, """
                {"granted":true,"userId":"%s","role":"AGENT","accountStatus":"ACTIVE","denialReason":null,
                 "checkedAt":"2026-10-13T02:00:00Z"}""".formatted(MAYA));
    }

    private static void decides(boolean allowed) {
        STUB.answer(DECISIONS, 200, """
                {"allowed":%s,"clientId":"%s","legalEntityId":"sg","action":"RECORD_OUTREACH","reason":null,
                 "checkedAt":"2026-10-13T02:00:00Z"}""".formatted(allowed, CLIENT));
    }

    private MvcTestResult logVisit() {
        return mvc.post().uri("/api/v1/outreach/clients/{id}/attempts", CLIENT)
                .header("Authorization", bearer(MAYA))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"direction":"INBOUND","channel":"BRANCH","purpose":"SERVICE","campaignId":null,
                         "outcome":"CONNECTED"}""")
                .exchange();
    }

    private int attempts() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM contact_attempt WHERE client_id = ?", Integer.class, CLIENT);
    }

    @Test
    void aGrantFromUserManagementLetsTheAgentIn() {
        assertThat(mvc.get().uri("/api/v1/outreach/clients/{id}", CLIENT).header("Authorization", bearer(MAYA)))
                .hasStatusOk()
                .bodyText().contains("Lim Integrated");
    }

    @Test
    void userManagementDownMeansServiceUnavailableAndNoClientData() {
        STUB.answer(CHECKS, 500, "{}");

        MvcTestResult result = mvc.get().uri("/api/v1/outreach/clients/{id}", CLIENT)
                .header("Authorization", bearer(MAYA)).exchange();

        assertThat(result).hasStatus(503).hasHeader("Retry-After", "5");
        assertThat(result).bodyText().contains("dependency-unavailable").doesNotContain("Lim Integrated");
    }

    @Test
    void clientManagementAllowingTheWriteRecordsTheAttempt() {
        decides(true);
        int before = attempts();

        assertThat(logVisit()).hasStatus(201);
        assertThat(attempts()).isEqualTo(before + 1);
    }

    @Test
    void clientManagementDenyingTheWriteLooksLikeAnUnknownClient() {
        decides(false);
        int before = attempts();

        assertThat(logVisit()).hasStatus(404);
        assertThat(attempts()).isEqualTo(before);
    }

    @Test
    void clientManagementTimingOutRefusesTheWrite() {
        STUB.answer(DECISIONS, 200, "{}", Duration.ofMillis(1500));
        int before = attempts();

        MvcTestResult result = logVisit();

        assertThat(result).hasStatus(503).hasHeader("Retry-After", "5");
        assertThat(attempts()).isEqualTo(before);
    }
}

package com.scrooge.crm.engagementoutreach.infrastructure.development;

import static org.assertj.core.api.Assertions.*;

import com.scrooge.crm.engagementoutreach.domain.scope.PublishedDataUnavailableException;
import com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed;
import com.scrooge.crm.engagementoutreach.infrastructure.snapshot.SnapshotCheckpoints;
import com.scrooge.crm.engagementoutreach.infrastructure.snapshot.SnapshotPublisher;
import com.scrooge.crm.engagementoutreach.support.Postgres17;
import java.time.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Real migrations, snapshot publication, transactions and rule engine; no source database access. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "crm.outreach.mode=integrated", "crm.outreach.scheduling.enabled=false",
        "crm.outreach.integration.user-management-base-url=https://user.example.test",
        "crm.outreach.integration.client-management-base-url=https://client.example.test",
        "crm.outreach.integration.token-uri=https://identity.example.test/oauth2/token",
        "crm.outreach.integration.client-id=seed-test-machine", "crm.outreach.integration.client-secret=synthetic",
        "crm.outreach.integration.legal-entity-id=test-entity", "crm.outreach.integration.audit-key-id=synthetic",
        "crm.outreach.integration.audit-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@Import(IntegratedDevelopmentSeedIT.TimeConfig.class)
class IntegratedDevelopmentSeedIT {
    static final Instant NOW = Instant.parse("2026-10-27T02:00:00Z");
    static final String OWNER = DevelopmentSeedCommandTest.OWNER;
    static final String OTHER = "b2222222-2222-4222-8222-222222222222";
    @Container @ServiceConnection static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);
    @Autowired IntegratedDevelopmentSeeder seeder;
    @Autowired SnapshotCheckpoints checkpoints;
    @Autowired SnapshotPublisher publisher;
    @Autowired JdbcTemplate jdbc;
    @Autowired TestClock clock;

    @TestConfiguration static class TimeConfig {
        @Bean @Primary TestClock testClock() { return new TestClock(); }
    }
    static class TestClock extends Clock {
        Instant now = NOW;
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }

    @BeforeEach void cleanDisposableDatabase() {
        clock.now = NOW;
        jdbc.execute("DROP TRIGGER IF EXISTS fail_seed_receipt ON development_seed_receipt");
        jdbc.execute("DROP FUNCTION IF EXISTS fail_seed_receipt()");
        jdbc.execute("""
            TRUNCATE outreach_workflow_dispatch,outreach_workflow_run,outreach_workflow_version,outreach_workflow, development_seed_receipt, snapshot_sync_anomaly, snapshot_publication, snapshot_sync_page,
                snapshot_sync_client, snapshot_sync_run, shared_audit_envelope, event_delivery, domain_event,
                attempt_log_response, scheduled_callback, campaign_membership, contact_attempt, channel_suppression,
                client_closure, engagement_transition, engagement_state, campaign, client_profile_snapshot, scheduled_job_run
            """);
    }

    List<SnapshotFeed.Facts> clients(String owner) {
        List<SnapshotFeed.Facts> clients = new ArrayList<>();
        for (int slot = 0; slot < 5; slot++) clients.add(new SnapshotFeed.Facts(DevelopmentSeedIds.client(owner, slot),
                "test-entity", owner, "Synthetic client " + slot, LocalDate.of(1980, 1, 1), LocalDate.of(2020, 1, 1),
                slot == 4 ? "INACTIVE" : "ACTIVE", slot == 4 ? "UNVERIFIED" : "APPROVED", List.of("Savings"), 1, "1000.0000"));
        return clients;
    }

    void publish(List<SnapshotFeed.Facts> clients) {
        var sorted = clients.stream().sorted((a, b) -> SnapshotFeed.compare(a.clientId(), b.clientId())).toList();
        var manifest = new SnapshotFeed.Manifest(1, UUID.randomUUID(), "test-entity", clock.instant(), clock.instant().plusSeconds(86400), sorted.size());
        var run = checkpoints.acceptManifest(checkpoints.startOrResume("test-entity", "seed-test-machine", clock.instant()), manifest, clock.instant());
        run = checkpoints.stage(run, new SnapshotFeed.Page(1, manifest.snapshotId(), manifest.legalEntityId(),
                manifest.capturedAt(), manifest.expiresAt(), sorted.size(), sorted, null), 100, clock.instant());
        assertThat(publisher.publish(run.id())).isTrue();
    }

    int count(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class); }

    @Test void freshSeedDerivesStatesAndCallbacksWithoutManufacturingSnapshots() {
        publish(clients(OWNER));
        assertThat(seeder.seedOnce()).isEqualTo(new IntegratedDevelopmentSeeder.Report(5, 3, 2));
        assertThat(count("campaign")).isEqualTo(2);
        assertThat(count("contact_attempt")).isEqualTo(3);
        assertThat(count("scheduled_callback")).isEqualTo(1);
        assertThat(count("development_seed_receipt")).isEqualTo(7);
        assertThat(count("client_profile_snapshot")).isEqualTo(5);
        assertThat(jdbc.queryForList("SELECT DISTINCT source FROM client_profile_snapshot", String.class)).containsExactly("SYNC");
        assertThat(jdbc.queryForObject("SELECT state FROM engagement_state WHERE client_id=?", String.class,
                DevelopmentSeedIds.client(OWNER, 0))).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT state FROM engagement_state WHERE client_id=?", String.class,
                DevelopmentSeedIds.client(OWNER, 1))).isEqualTo("DORMANT");
        assertThat(jdbc.queryForObject("SELECT status FROM campaign_membership WHERE campaign_id=? AND client_id=?", String.class,
                seeder.campaignId(true), DevelopmentSeedIds.client(OWNER, 2))).isEqualTo("CALLBACK_HELD");
        assertThat(jdbc.queryForList("SELECT DISTINCT legal_entity_id FROM campaign", String.class)).containsExactly("test-entity");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM contact_attempt WHERE source='DEMO_SEED' AND priority_score_at_contact IS NOT NULL", Integer.class)).isEqualTo(3);
    }

    @Test void realMaintenanceEntryPointExitsWithoutStartingAnHttpServer(@org.junit.jupiter.api.io.TempDir Path directory) throws Exception {
        clock.now = Instant.now();
        publish(clients(OWNER));
        var command = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"),
                "com.scrooge.crm.engagementoutreach.EngagementOutreachApplication");
        var env = command.environment(); env.clear();
        env.putAll(Map.of("CRM_MAINTENANCE_COMMAND", "seed-development", "CRM_OUTREACH_DEVELOPMENT_SEED_ENABLED", "true",
                "CRM_DEPLOYMENT_ENVIRONMENT", "local", "CRM_OUTREACH_MODE", "integrated",
                "CRM_OUTREACH_DEVELOPMENT_SEED_WAIT_SECONDS", "0", "SPRING_CONFIG_LOCATION", "classpath:/application.yml",
                "CRM_OUTREACH_DB_URL", POSTGRES.getJdbcUrl(), "CRM_OUTREACH_DB_USERNAME", POSTGRES.getUsername(),
                "CRM_OUTREACH_DB_PASSWORD", POSTGRES.getPassword(), "SPRING_FLYWAY_ENABLED", "false"));
        env.putAll(Map.of("CRM_OUTREACH_COGNITO_ISSUER_URI", "https://identity.example.test",
                "CRM_OUTREACH_COGNITO_JWK_SET_URI", "https://identity.example.test/keys", "CRM_OUTREACH_COGNITO_ALLOWED_CLIENT_IDS", "synthetic",
                "CRM_OUTREACH_USER_MANAGEMENT_BASE_URL", "https://user.example.test",
                "CRM_OUTREACH_CLIENT_MANAGEMENT_BASE_URL", "https://client.example.test",
                "CRM_OUTREACH_MACHINE_TOKEN_URI", "https://identity.example.test/oauth2/token",
                "CRM_OUTREACH_MACHINE_CLIENT_ID", "seed-test-machine", "CRM_OUTREACH_MACHINE_CLIENT_SECRET", "synthetic",
                "CRM_OUTREACH_LEGAL_ENTITY_ID", "test-entity", "CRM_OUTREACH_AUDIT_KEY_ID", "synthetic"));
        env.put("CRM_OUTREACH_AUDIT_KEY", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        // Even inherited worker enablement must be overridden by the maintenance entry point.
        env.put("CRM_OUTREACH_SNAPSHOT_SYNC_ENABLED", "true");
        Path output = directory.resolve("maintenance.log");
        var process = command.redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).as(Files.readString(output)).isZero();
            assertThat(Files.readString(output)).contains("Development outreach seed: Report")
                    .doesNotContain("Tomcat started", "Netty started");
            assertThat(count("contact_attempt")).isEqualTo(3);
        } finally { if (process.isAlive()) process.destroyForcibly(); }
    }

    @Test void repeatPreservesEditedCampaignsCancelledCallbacksAndHistory() {
        publish(clients(OWNER)); seeder.seedOnce();
        jdbc.update("UPDATE campaign SET name='Edited by Admin', status='PAUSED' WHERE campaign_id=?", seeder.campaignId(true));
        jdbc.update("UPDATE scheduled_callback SET status='CANCELLED', resolved_at=?", java.sql.Timestamp.from(NOW));
        int events = count("domain_event");
        assertThat(seeder.seedOnce().insertedAttempts()).isZero();
        assertThat(count("contact_attempt")).isEqualTo(3);
        assertThat(count("domain_event")).isEqualTo(events);
        assertThat(jdbc.queryForObject("SELECT name FROM campaign WHERE campaign_id=?", String.class, seeder.campaignId(true))).isEqualTo("Edited by Admin");
        assertThat(jdbc.queryForList("SELECT status FROM scheduled_callback", String.class)).containsExactly("CANCELLED");
    }

    @Test void laterAgentsGetFixturesWithoutDuplicatingTheFirstAgentsHistory() {
        publish(clients(OWNER)); seeder.seedOnce();
        var all = new ArrayList<>(clients(OWNER)); all.addAll(clients(OTHER));
        publish(all);
        assertThat(seeder.seedOnce().insertedAttempts()).isEqualTo(3);
        assertThat(count("campaign")).isEqualTo(2);
        assertThat(count("contact_attempt")).isEqualTo(6);
        assertThat(count("scheduled_callback")).isEqualTo(2);
    }

    @Test void editedCampaignDatesAreRespectedWhenANewAgentArrives() {
        publish(clients(OWNER)); seeder.seedOnce();
        jdbc.update("UPDATE campaign SET start_date=? WHERE campaign_id=?", LocalDate.ofInstant(NOW, ZoneOffset.UTC).minusDays(1), seeder.campaignId(true));
        var all = new ArrayList<>(clients(OWNER)); all.addAll(clients(OTHER)); publish(all);
        assertThat(seeder.seedOnce().insertedAttempts()).isZero();
        assertThat(count("contact_attempt")).isEqualTo(3);
    }

    @Test void missingOrStalePublicationCommitsNothing() {
        assertThatThrownBy(seeder::seedOnce).isInstanceOf(PublishedDataUnavailableException.class);
        publish(clients(OWNER)); clock.now = NOW.plusSeconds(3600);
        assertThatThrownBy(seeder::seedOnce).isInstanceOf(PublishedDataUnavailableException.class);
        assertThat(count("campaign")).isZero();
        assertThat(count("contact_attempt")).isZero();
        assertThat(count("development_seed_receipt")).isZero();
    }

    @Test void waitsForCaptureAfterTheSourceSeedCompleted() {
        publish(clients(OWNER));
        assertThatThrownBy(() -> seeder.seedOnce(NOW.plusSeconds(1))).isInstanceOf(PublishedDataUnavailableException.class);
        assertThat(count("campaign")).isZero();
        clock.now = NOW.plusSeconds(2);
        publish(clients(OWNER));
        assertThat(seeder.seedOnce(NOW.plusSeconds(1)).insertedAttempts()).isEqualTo(3);
    }

    @Test void preservesExistingContactActivityWithoutAddingSyntheticHistory() {
        publish(clients(OWNER));
        UUID client = DevelopmentSeedIds.client(OWNER, 0);
        jdbc.update("""
            INSERT INTO contact_attempt(attempt_id,client_id,agent_id,direction,channel,purpose,outcome,
                occurred_at,recorded_at,recorded_by,idempotency_key,source)
            VALUES (?,?,?,'INBOUND','PHONE','RELATIONSHIP','CONNECTED',?,?,?,'user-activity','AGENT')
            """, UUID.randomUUID(), client, OWNER, java.sql.Timestamp.from(NOW), java.sql.Timestamp.from(NOW), OWNER);
        assertThat(seeder.seedOnce().insertedAttempts()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM contact_attempt WHERE client_id=?", Integer.class, client)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT disposition FROM development_seed_receipt WHERE fixture_key=?", String.class,
                "test-entity:client:" + client)).isEqualTo("EXISTING_ACTIVITY");
    }

    @Test void ignoresUnrelatedReassignedAndInactiveClients() {
        var clients = clients(OWNER);
        var original = clients.getFirst();
        clients.set(0, new SnapshotFeed.Facts(original.clientId(), "test-entity", OTHER, "Reassigned synthetic client",
                original.dateOfBirth(), original.relationshipStart(), "ACTIVE", "APPROVED", List.of("Savings"), 1, "1000.0000"));
        clients.add(new SnapshotFeed.Facts(UUID.randomUUID(), "test-entity", OWNER, "Unrelated client",
                original.dateOfBirth(), original.relationshipStart(), "ACTIVE", "APPROVED", List.of("Savings"), 1, "1000.0000"));
        publish(clients);
        assertThat(seeder.seedOnce().insertedAttempts()).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT client_id FROM contact_attempt", UUID.class))
                .containsExactlyInAnyOrder(DevelopmentSeedIds.client(OWNER, 1), DevelopmentSeedIds.client(OWNER, 2));
    }

    @Test void concurrentRunsCreateEachFixtureOnce() throws Exception {
        publish(clients(OWNER));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> seeder.seedOnce()); var b = pool.submit(() -> seeder.seedOnce());
            assertThat(a.get(30, TimeUnit.SECONDS).insertedAttempts() + b.get(30, TimeUnit.SECONDS).insertedAttempts()).isEqualTo(3);
        }
        assertThat(count("contact_attempt")).isEqualTo(3);
        assertThat(count("development_seed_receipt")).isEqualTo(7);
    }

    @Test void failedClientTransactionRollsBackAndLaterRunRepairsOnlyMissingFixtures() {
        publish(clients(OWNER));
        String fixture = "test-entity:client:" + DevelopmentSeedIds.client(OWNER, 2);
        jdbc.execute("CREATE FUNCTION fail_seed_receipt() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.fixture_key = '" + fixture
                + "' THEN RAISE EXCEPTION 'test failure'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER fail_seed_receipt BEFORE INSERT ON development_seed_receipt FOR EACH ROW EXECUTE FUNCTION fail_seed_receipt()");
        assertThatThrownBy(seeder::seedOnce).isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM contact_attempt WHERE client_id=?", Integer.class,
                DevelopmentSeedIds.client(OWNER, 2))).isZero();
        assertThat(count("scheduled_callback")).isZero();
        jdbc.execute("DROP TRIGGER fail_seed_receipt ON development_seed_receipt");
        seeder.seedOnce();
        assertThat(count("contact_attempt")).isEqualTo(3);
        assertThat(count("scheduled_callback")).isEqualTo(1);
        assertThat(count("development_seed_receipt")).isEqualTo(7);
    }
}

package com.scrooge.crm.engagementoutreach.infrastructure.snapshot;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static org.assertj.core.api.Assertions.*;
import com.scrooge.crm.engagementoutreach.domain.snapshot.*;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.infrastructure.config.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Real PostgreSQL, Flyway and domain services; HTTP/OAuth behavior is covered by HttpSnapshotFeedTest. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(SnapshotSyncIT.TimeConfig.class)
class SnapshotSyncIT {
    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);
    static final Instant NOW = Instant.parse("2026-10-21T04:00:00Z");
    static final UUID A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID B = UUID.fromString("80000000-0000-0000-0000-000000000001");
    @Autowired SnapshotCheckpoints checkpoints;
    @Autowired SnapshotPublisher publisher;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired BusinessCalendar calendar;
    @Autowired TestClock clock;
    final List<SnapshotSyncJob> jobs = new ArrayList<>();

    @TestConfiguration static class TimeConfig {
        @Bean @Primary TestClock testClock() { return new TestClock(); }
    }
    static class TestClock extends Clock {
        Instant now = NOW;
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }
    @BeforeEach void cleanIsolatedContainer() {
        clock.now = NOW;
        jdbc.execute("DROP TRIGGER IF EXISTS fail_publication ON snapshot_publication");
        jdbc.execute("DROP FUNCTION IF EXISTS fail_publication()");
        jdbc.execute("DROP TRIGGER IF EXISTS fail_staging ON snapshot_sync_client");
        jdbc.execute("DROP FUNCTION IF EXISTS fail_staging()");
        // Only this class's disposable Testcontainer; never an application/demo database.
        jdbc.execute("""
            TRUNCATE outreach_workflow_dispatch,outreach_workflow_run,outreach_workflow_version,outreach_workflow, snapshot_sync_anomaly, snapshot_publication, snapshot_sync_page, snapshot_sync_client,
                snapshot_sync_run, shared_audit_envelope, event_delivery, domain_event, attempt_log_response,
                scheduled_callback, campaign_membership, contact_attempt, channel_suppression, client_closure,
                engagement_transition, engagement_state, campaign, client_profile_snapshot, scheduled_job_run
            """);
    }
    @AfterEach void closeWorkers() { jobs.forEach(SnapshotSyncJob::close); }
    SnapshotSyncJob job(SnapshotFeed feed) {
        var config = new IntegrationProperties("http://127.0.0.1", "http://127.0.0.1", "http://127.0.0.1/token",
                "machine", "synthetic", "sg", "key", Base64.getEncoder().encodeToString(new byte[32]), "auth", "audit", "access");
        var job = new SnapshotSyncJob(dataSource, checkpoints, publisher, () -> feed,
                new ModeProperties(OutreachMode.INTEGRATED), new SnapshotSyncProperties(true), config, calendar, new SimpleMeterRegistry());
        jobs.add(job); return job;
    }
    static SnapshotFeed.Manifest manifest(int count, Instant at) {
        return new SnapshotFeed.Manifest(1, UUID.randomUUID(), "sg", at, at.plusSeconds(86400), count);
    }
    static SnapshotFeed.Facts facts(UUID id, String owner, String lifecycle) {
        return new SnapshotFeed.Facts(id, "sg", owner, "Synthetic client", LocalDate.of(1980, 1, 1),
                LocalDate.of(2020, 1, 1), lifecycle, "APPROVED", List.of("Savings"), 1, "0.0000");
    }
    static SnapshotFeed.Page page(SnapshotFeed.Manifest m, List<SnapshotFeed.Facts> facts, String cursor) {
        return new SnapshotFeed.Page(m.schemaVersion(), m.snapshotId(), m.legalEntityId(), m.capturedAt(), m.expiresAt(), m.totalClients(), facts, cursor);
    }
    SnapshotCheckpoints.Run ready(SnapshotFeed.Manifest m, SnapshotFeed.Facts... facts) {
        var run = checkpoints.startOrResume("sg", "machine", clock.instant());
        run = checkpoints.acceptManifest(run, m, clock.instant());
        return checkpoints.stage(run, page(m, List.of(facts), null), 500, clock.instant());
    }
    void publish(SnapshotFeed.Facts... facts) { assertThat(publisher.publish(ready(manifest(facts.length, clock.instant()), facts).id())).isTrue(); }
    int count(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class); }
    String value(String column, String table, UUID id) { return jdbc.queryForObject("SELECT " + column + " FROM " + table + " WHERE client_id = ?", String.class, id); }
    static class Feed implements SnapshotFeed {
        final Manifest manifest;
        final List<UUID> keys = new ArrayList<>();
        final List<String> cursors = new ArrayList<>();
        final Map<String, Page> pages = new HashMap<>();
        boolean loseCapture, failPage;
        Feed(Manifest manifest) { this.manifest = manifest; }
        public Manifest capture(UUID key) {
            keys.add(key);
            if (loseCapture) { loseCapture = false; throw new SnapshotFault(SnapshotFault.Kind.UNAVAILABLE); }
            return manifest;
        }
        public Page page(Manifest manifest, String cursor, int size) {
            cursors.add(cursor);
            if (failPage && cursor != null) { failPage = false; throw new SnapshotFault(SnapshotFault.Kind.UNAVAILABLE); }
            return pages.get(cursor == null ? "" : cursor);
        }
    }
    @Test void lostCreationResponseAndPageFailureResumeWithOriginalKeyAndCursor() {
        var feed = new Feed(manifest(2, NOW)); feed.loseCapture = true; feed.failPage = true;
        feed.pages.put("", page(feed.manifest, List.of(facts(A, "new", "ACTIVE")), "opaque"));
        feed.pages.put("opaque", page(feed.manifest, List.of(facts(B, "new", "ACTIVE")), null));
        assertThat(job(feed).runOnce()).isEqualTo("UNAVAILABLE");
        var run = checkpoints.startOrResume("sg", "machine", NOW);
        assertThat(run.phase()).isEqualTo("CREATE");
        assertThat(job(feed).runOnce()).isEqualTo("UNAVAILABLE");
        assertThat(feed.keys).containsExactly(run.key(), run.key());
        assertThat(count("snapshot_sync_client")).isEqualTo(1);
        assertThat(count("client_profile_snapshot")).isZero(); assertThat(count("snapshot_publication")).isZero();
        assertThat(job(feed).runOnce()).isEqualTo("PUBLISHED");
        assertThat(feed.cursors).containsExactly(null, "opaque", "opaque");
        assertThat(count("client_profile_snapshot")).isEqualTo(2);
        assertThat(count("engagement_state")).isEqualTo(2);
        assertThat(count("snapshot_sync_client")).isZero();
        assertThat(job(feed).runOnce()).isEqualTo("NOT_DUE");
        assertThat(publisher.publish(run.id())).isFalse();
    }
    UUID campaign(String entity) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO campaign(campaign_id,legal_entity_id,name,kind,status,start_date,attempt_cap,criteria,created_by,created_at,updated_at)
            VALUES (?,?,'Synthetic campaign','LIFECYCLE','ACTIVE','2020-01-01',3,
                '{"all":[{"field":"activeAccountCount","op":"gte","value":1}]}','admin',?,?)
            """, id, entity, SnapshotCheckpoints.time(NOW), SnapshotCheckpoints.time(NOW));
        return id;
    }
    @Test void accountOnlyChangeRefreshesMembershipAndOwnerWhilePreservingHistory() {
        campaign("sg"); publish(facts(A, "old", "ACTIVE"));
        assertThat(value("status", "campaign_membership", A)).isEqualTo("ELIGIBLE");
        clock.now = NOW.plusSeconds(900);
        var old = facts(A, "new", "ACTIVE");
        var changed = new SnapshotFeed.Facts(A, "sg", "new", old.displayName(), old.dateOfBirth(), old.relationshipStart(),
                "ACTIVE", "APPROVED", List.of(), 0, "0.0000");
        publish(changed);
        assertThat(value("status", "campaign_membership", A)).isEqualTo("INELIGIBLE");
        assertThat(value("owning_agent_id", "campaign_membership", A)).isEqualTo("new");
        assertThat(count("client_closure")).isZero();
    }
    @Test void pendingDocumentReviewsDoNotBlockPublicationOrBecomeEligible() {
        campaign("sg");
        var incoming = new ArrayList<SnapshotFeed.Facts>();
        incoming.add(facts(A, "agent", "ACTIVE"));
        int index = 2;
        for (String state : List.of("PENDING_SUBMISSION", "PROCESSING", "MANUAL_REVIEW_REQUIRED")) {
            var pending = facts(new UUID(0, index++), "agent", "INACTIVE");
            incoming.add(new SnapshotFeed.Facts(pending.clientId(), pending.legalEntityId(), pending.owningAgentId(),
                    pending.displayName(), pending.dateOfBirth(), pending.relationshipStart(), pending.clientLifecycle(),
                    state, pending.accountTypes(), pending.activeAccountCount(), pending.totalInitialDeposit()));
        }
        publish(incoming.toArray(SnapshotFeed.Facts[]::new));
        assertThat(count("client_profile_snapshot")).isEqualTo(4);
        assertThat(count("snapshot_publication")).isEqualTo(1);
        assertThat(value("verification_status", "client_profile_snapshot", A)).isEqualTo("APPROVED");
        assertThat(value("status", "campaign_membership", A)).isEqualTo("ELIGIBLE");
        for (var pending : incoming.subList(1, incoming.size())) {
            assertThat(value("verification_status", "client_profile_snapshot", pending.clientId())).isEqualTo("UNVERIFIED");
            assertThat(value("status", "campaign_membership", pending.clientId())).isEqualTo("SUPPRESSED");
            assertThat(value("status_reason", "campaign_membership", pending.clientId()))
                    .isEqualTo("Client is not active and verified in Client Management");
        }
    }
    @Test void foreignCampaignRefusesPublicationAndSourceWithoutChangingAnyRows() {
        campaign("other");
        var feed = new Feed(manifest(0, NOW));
        assertThat(job(feed).runOnce()).isEqualTo("LOCAL_STATE");
        assertThat(feed.keys).isEmpty(); assertThat(count("snapshot_sync_run")).isZero();
        assertThat(count("campaign")).isEqualTo(1);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = {-1, 3600, 86400})
    void futureStaleAndExpiredCaptureFailClosed(long age) {
        var m = manifest(0, NOW.minusSeconds(age));
        assertThatThrownBy(() -> checkpoints.acceptManifest(checkpoints.startOrResume("sg", "machine", NOW), m, NOW))
                .isInstanceOfSatisfying(SnapshotFault.class, fault -> assertThat(fault.kind()).isEqualTo(
                        age < 0 ? SnapshotFault.Kind.INVALID : age == 3600 ? SnapshotFault.Kind.STALE : SnapshotFault.Kind.EXPIRED));
        assertThat(count("snapshot_publication")).isZero();
        assertThat(count("client_profile_snapshot")).isZero();
    }
    @Test void ageCrossingDuringPublicationRollsBackRatherThanRenewingFreshness() {
        var run = ready(manifest(1, NOW.minusSeconds(3599)), facts(A, "new", "ACTIVE"));
        clock.now = NOW.plusSeconds(1);
        assertThatThrownBy(() -> publisher.publish(run.id())).isInstanceOf(SnapshotFault.class);
        assertThat(count("client_profile_snapshot")).isZero();
        assertThat(checkpoints.get(run.id(), false).phase()).isEqualTo("READY");
    }
    @Test void atomicPublicationIsInvisibleUntilMarkerAndDerivedStateCommitTogether() throws Exception {
        publish(facts(A, "old", "ACTIVE")); clock.now = NOW.plusSeconds(900);
        var run = ready(manifest(1, clock.now), facts(A, "new", "DELETED"));
        // Pause after live/derived writes but before marker commit, using a test-only DB barrier.
        jdbc.execute("CREATE FUNCTION fail_publication() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN PERFORM pg_advisory_xact_lock(1234567); RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER fail_publication BEFORE INSERT OR UPDATE ON snapshot_publication FOR EACH ROW EXECUTE FUNCTION fail_publication()");
        try (var blocker = dataSource.getConnection(); var stmt = blocker.prepareStatement("SELECT pg_advisory_lock(1234567)")) {
            stmt.execute();
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var publishing = executor.submit(() -> publisher.publish(run.id()));
                try {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                    while (jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted", Integer.class) == 0) {
                        assertThat(System.nanoTime()).isLessThan(deadline); Thread.sleep(10);
                    }
                    var before = jdbc.queryForMap("""
                        SELECT s.owning_agent_id,e.state,p.run_id FROM client_profile_snapshot s
                        JOIN engagement_state e USING(client_id) CROSS JOIN snapshot_publication p WHERE s.client_id = ?
                        """, A);
                    assertThat(before.get("owning_agent_id")).isEqualTo("old");
                    assertThat(before.get("state")).isNotEqualTo("CLOSED");
                    assertThat(before.get("run_id")).isNotEqualTo(run.id());
                } finally { try (var unlock = blocker.prepareStatement("SELECT pg_advisory_unlock(1234567)")) { unlock.execute(); } }
                assertThat(publishing.get(15, TimeUnit.SECONDS)).isTrue();
            }
        }
        assertThat(value("owning_agent_id", "client_profile_snapshot", A)).isEqualTo("new");
        assertThat(value("state", "engagement_state", A)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("SELECT run_id FROM snapshot_publication", UUID.class)).isEqualTo(run.id());
    }
    @Test void representativeGenerationRefreshesAllClientsWithinOnePublication() {
        campaign("sg");
        var facts = java.util.stream.IntStream.rangeClosed(1, 200)
                .mapToObj(i -> facts(new UUID(0, i), "agent", "ACTIVE")).toArray(SnapshotFeed.Facts[]::new);
        long usedBefore = java.lang.management.ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
        long started = System.nanoTime(); publish(facts);
        System.out.println("Snapshot Stage B: 200-client campaign publication milliseconds=" + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
                + ", observed heap delta bytes=" + (java.lang.management.ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() - usedBefore));
        assertThat(count("client_profile_snapshot")).isEqualTo(200);
        assertThat(count("campaign_membership")).isEqualTo(200);
        assertThat(count("engagement_state")).isEqualTo(200);
        assertThat(count("snapshot_publication")).isEqualTo(1);
    }
    @Test void failedPageCommitLeavesNeitherPartialFactsNorAdvancedCursor() {
        var m = manifest(2, NOW);
        var run = checkpoints.acceptManifest(checkpoints.startOrResume("sg", "machine", NOW), m, NOW);
        jdbc.execute("CREATE FUNCTION fail_staging() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.client_id = '80000000-0000-0000-0000-000000000001'::uuid THEN RAISE EXCEPTION 'synthetic'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER fail_staging BEFORE INSERT ON snapshot_sync_client FOR EACH ROW EXECUTE FUNCTION fail_staging()");
        var complete = page(m, List.of(facts(A, "agent", "ACTIVE"), facts(B, "agent", "ACTIVE")), null);
        assertThatThrownBy(() -> checkpoints.stage(run, complete, 100, NOW)).isInstanceOf(RuntimeException.class);
        assertThat(count("snapshot_sync_client")).isZero(); assertThat(count("snapshot_sync_page")).isZero();
        assertThat(checkpoints.get(run.id(), false)).isEqualTo(run);
        jdbc.execute("DROP TRIGGER fail_staging ON snapshot_sync_client");
        assertThat(checkpoints.stage(run, complete, 100, NOW).phase()).isEqualTo("READY");
    }
    @Test void sourceDeletionPreservesExistingDoNotContactClosureAndResolvedCallbacks() {
        publish(facts(A, "old", "ACTIVE")); callback(A, "DONE");
        jdbc.update("INSERT INTO client_closure(closure_id,client_id,reason,closed_by,closed_at) VALUES (?,?,'DO_NOT_CONTACT','old',?)",
                UUID.randomUUID(), A, SnapshotCheckpoints.time(NOW));
        var closure = jdbc.queryForMap("SELECT * FROM client_closure");
        var callback = jdbc.queryForMap("SELECT * FROM scheduled_callback");
        clock.now = NOW.plusSeconds(900); publish(facts(A, "new", "DELETED"));
        assertThat(jdbc.queryForMap("SELECT * FROM client_closure")).isEqualTo(closure);
        assertThat(jdbc.queryForMap("SELECT * FROM scheduled_callback")).isEqualTo(callback);
        assertThat(value("state", "engagement_state", A)).isEqualTo("CLOSED");
    }
    @Test void olderPublicationAndChangedCallerCannotReplaceCurrentGeneration() {
        publish(facts(A, "old", "ACTIVE")); clock.now = NOW.plusSeconds(900);
        var old = ready(manifest(1, NOW.minusSeconds(1)), facts(A, "new", "ACTIVE"));
        assertThatThrownBy(() -> publisher.publish(old.id())).isInstanceOf(SnapshotFault.class);
        assertThatThrownBy(() -> checkpoints.requireLocal("sg", "another-machine")).isInstanceOf(SnapshotFault.class);
        assertThat(value("owning_agent_id", "client_profile_snapshot", A)).isEqualTo("old");
    }
    @Test void publicationLockTimeoutKeepsReadyCheckpointAndPreviousGenerationForRetry() throws Exception {
        publish(facts(A, "old", "ACTIVE")); clock.now = NOW.plusSeconds(900);
        var run = ready(manifest(1, clock.now), facts(A, "new", "ACTIVE"));
        var feed = new Feed(run.manifest());
        try (var blocker = dataSource.getConnection(); var stmt = blocker.createStatement()) {
            blocker.setAutoCommit(false); stmt.execute("LOCK TABLE client_profile_snapshot IN ROW EXCLUSIVE MODE");
            try {
                assertThat(job(feed).runOnce()).isEqualTo("UNAVAILABLE");
                assertThat(checkpoints.get(run.id(), false).phase()).isEqualTo("READY");
                assertThat(value("owning_agent_id", "client_profile_snapshot", A)).isEqualTo("old");
            } finally { blocker.rollback(); }
        }
        assertThat(job(feed).runOnce()).isEqualTo("PUBLISHED"); assertThat(feed.keys).isEmpty();
        assertThat(value("owning_agent_id", "client_profile_snapshot", A)).isEqualTo("new");
    }
    @Test void attemptCommittedDuringDownloadParticipatesInPublicationRefresh() {
        publish(facts(A, "old", "ACTIVE"));
        assertThat(value("state", "engagement_state", A)).isEqualTo("DORMANT");
        clock.now = NOW.plusSeconds(900);
        var run = ready(manifest(1, clock.now), facts(A, "new", "ACTIVE"));
        callback(A, "OPEN"); // A local write committed after source capture/staging.
        assertThat(publisher.publish(run.id())).isTrue();
        assertThat(value("state", "engagement_state", A)).isEqualTo("ACTIVE");
        assertThat(value("agent_id", "contact_attempt", A)).isEqualTo("old");
        assertThat(value("notes", "contact_attempt", A)).isEqualTo("historical note");
        assertThat(value("agent_id", "scheduled_callback", A)).isEqualTo("new");
    }
    @Test void repeatedPageIsIdempotentButConflictingContentRollsBack() {
        var m = manifest(2, NOW); var initial = checkpoints.acceptManifest(checkpoints.startOrResume("sg", "machine", NOW), m, NOW);
        var first = page(m, List.of(facts(A, "first", "ACTIVE")), "next");
        var staged = checkpoints.stage(initial, first, 100, NOW);
        assertThat(checkpoints.stage(initial, first, 100, NOW)).isEqualTo(staged);
        assertThatThrownBy(() -> checkpoints.stage(initial, page(m, List.of(facts(A, "changed", "ACTIVE")), "next"), 100, NOW))
                .isInstanceOf(SnapshotFault.class);
        assertThat(count("snapshot_sync_client")).isEqualTo(1);
        assertThat(checkpoints.get(initial.id(), false).count()).isEqualTo(1);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"duplicate", "order", "cycle", "missing", "foreign", "empty"})
    void invalidCompleteOrPartialPagesNeverAffectLiveGeneration(String kind) {
        publish(facts(A, "original", "ACTIVE")); clock.now = NOW.plusSeconds(900);
        var m = manifest(3, clock.now); var run = checkpoints.acceptManifest(checkpoints.startOrResume("sg", "machine", clock.now), m, clock.now);
        run = checkpoints.stage(run, page(m, List.of(facts(B, "changed", "ACTIVE")), "one"), 100, clock.now);
        var payload = switch (kind) {
            case "duplicate" -> page(m, List.of(facts(B, "changed", "ACTIVE")), "two");
            case "order" -> page(m, List.of(facts(A, "changed", "ACTIVE")), "two");
            case "cycle" -> page(m, List.of(facts(UUID.fromString("90000000-0000-0000-0000-000000000001"), "changed", "ACTIVE")), "one");
            case "foreign" -> new SnapshotFeed.Page(1, m.snapshotId(), "other", m.capturedAt(), m.expiresAt(), 3, List.of(), null);
            case "empty" -> page(m, List.of(), "two");
            default -> page(m, List.of(), null);
        };
        var requested = run;
        assertThatThrownBy(() -> checkpoints.stage(requested, payload, 100, clock.now)).isInstanceOf(SnapshotFault.class);
        assertThat(value("owning_agent_id", "client_profile_snapshot", A)).isEqualTo("original");
        assertThat(value("client_lifecycle", "client_profile_snapshot", A)).isEqualTo("ACTIVE");
        assertThat(count("snapshot_publication")).isEqualTo(1);
        assertThat(count("snapshot_sync_client")).isEqualTo(1);
    }
    @Test void publicationFailureRollsBackFactsDerivedStateOutboxAndMarkerThenReadyRetrySucceeds() {
        publish(facts(A, "old", "ACTIVE"));
        int events = count("domain_event"), transitions = count("engagement_transition");
        var oldMarker = jdbc.queryForMap("SELECT * FROM snapshot_publication");
        clock.now = NOW.plusSeconds(900);
        var run = ready(manifest(1, clock.now), facts(A, "new", "DELETED"));
        jdbc.execute("CREATE FUNCTION fail_publication() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'synthetic failure'; END $$");
        jdbc.execute("CREATE TRIGGER fail_publication BEFORE INSERT OR UPDATE ON snapshot_publication FOR EACH ROW EXECUTE FUNCTION fail_publication()");
        assertThatThrownBy(() -> publisher.publish(run.id())).isInstanceOf(RuntimeException.class);
        assertThat(value("owning_agent_id", "client_profile_snapshot", A)).isEqualTo("old");
        assertThat(value("state", "engagement_state", A)).isNotEqualTo("CLOSED");
        assertThat(count("client_closure")).isZero(); assertThat(count("domain_event")).isEqualTo(events);
        assertThat(count("engagement_transition")).isEqualTo(transitions);
        assertThat(jdbc.queryForMap("SELECT * FROM snapshot_publication")).isEqualTo(oldMarker);
        assertThat(checkpoints.get(run.id(), false).phase()).isEqualTo("READY");
        assertThat(count("snapshot_sync_client")).isEqualTo(1);
        jdbc.execute("DROP TRIGGER fail_publication ON snapshot_publication");
        assertThat(publisher.publish(run.id())).isTrue();
        assertThat(value("owning_agent_id", "client_profile_snapshot", A)).isEqualTo("new");
        assertThat(value("state", "engagement_state", A)).isEqualTo("CLOSED");
        int after = count("domain_event");
        assertThat(publisher.publish(run.id())).isFalse(); assertThat(count("domain_event")).isEqualTo(after);
    }
    void callback(UUID client, String status) {
        UUID attempt = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO contact_attempt(attempt_id,client_id,agent_id,direction,channel,purpose,outcome,
                notes,callback_at,occurred_at,recorded_at,recorded_by,idempotency_key,source)
            VALUES (?,?,'old','OUTBOUND','PHONE','RELATIONSHIP','CALLBACK_REQUESTED','historical note',?,?,?,'old',?,'AGENT')
            """, attempt, client, SnapshotCheckpoints.time(NOW.plusSeconds(3600)), SnapshotCheckpoints.time(NOW), SnapshotCheckpoints.time(NOW), attempt.toString());
        jdbc.update("INSERT INTO scheduled_callback(callback_id,client_id,agent_id,due_at,source_attempt_id,status) VALUES (?,?,'old',?,?,?)",
                UUID.randomUUID(), client, SnapshotCheckpoints.time(NOW.plusSeconds(3600)), attempt, status);
    }
    @Test void reassignDeletionAbsenceAndReappearancePreserveHistoryAndClosure() {
        publish(facts(A, "old", "ACTIVE"), facts(B, "old", "ACTIVE"));
        callback(A, "OPEN"); callback(B, "OPEN");
        var history = jdbc.queryForList("SELECT to_jsonb(a)::text FROM contact_attempt a ORDER BY client_id", String.class);
        clock.now = NOW.plusSeconds(900); publish(facts(A, "new", "ACTIVE"));
        assertThat(value("agent_id", "scheduled_callback", A)).isEqualTo("new");
        assertThat(value("status", "scheduled_callback", B)).isEqualTo("CANCELLED");
        assertThat(value("client_lifecycle", "client_profile_snapshot", B)).isEqualTo("DELETED");
        assertThat(value("state", "engagement_state", B)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForList("SELECT to_jsonb(a)::text FROM contact_attempt a ORDER BY client_id", String.class)).isEqualTo(history);
        var closure = jdbc.queryForMap("SELECT * FROM client_closure WHERE client_id = ?", B);
        clock.now = NOW.plusSeconds(1800); publish(facts(A, "new", "ACTIVE"), facts(B, "new", "ACTIVE"));
        assertThat(value("state", "engagement_state", B)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForMap("SELECT * FROM client_closure WHERE client_id = ?", B)).isEqualTo(closure);
        assertThat(count("snapshot_sync_anomaly")).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT to_jsonb(a)::text FROM contact_attempt a ORDER BY client_id", String.class)).isEqualTo(history);
    }
    @Test void zeroAndLargeDepositsAndLongUnknownAccountTypesArePreserved() {
        var zero = facts(A, "agent", "ACTIVE");
        var big = new SnapshotFeed.Facts(B, "sg", "agent", "Large aggregate", zero.dateOfBirth(), zero.relationshipStart(),
                "ACTIVE", "APPROVED", List.of("UnfamiliarProductOverTwentyCharacters"), 99, "99999999999999999999999.0000");
        publish(zero, big);
        assertThat(value("total_initial_deposit::text", "client_profile_snapshot", A)).isEqualTo("0.0000");
        assertThat(value("total_initial_deposit::text", "client_profile_snapshot", B)).isEqualTo(big.totalInitialDeposit());
        assertThat(value("account_types::text", "client_profile_snapshot", B)).contains(big.accountTypes().getFirst());
        assertThat(count("client_closure")).isZero();
    }
    @Test void expiredOrStaleRunsReplaceKeyExactlyOnceAndNeverReplaceLastPublication() {
        publish(facts(A, "old", "ACTIVE"));
        clock.now = NOW.plusSeconds(900);
        var run = checkpoints.startOrResume("sg", "machine", clock.now);
        var replacement = checkpoints.abandonAndReplace(run, clock.now, "EXPIRED");
        assertThat(checkpoints.abandonAndReplace(run, clock.now, "EXPIRED")).isEqualTo(replacement);
        assertThat(replacement.key()).isNotEqualTo(run.key()); assertThat(count("snapshot_sync_run")).isEqualTo(3);
        var feed = new Feed(manifest(0, NOW.minusSeconds(3600)));
        assertThat(job(feed).runOnce()).isEqualTo("STALE");
        assertThat(value("owning_agent_id", "client_profile_snapshot", A)).isEqualTo("old");
        assertThat(count("snapshot_publication")).isEqualTo(1);
        assertThat(count("snapshot_sync_client")).isZero();
    }
    @Test void source410RetainsReplacementKeyAcrossRestartAndLostResponse() {
        var original = checkpoints.startOrResume("sg", "machine", NOW);
        SnapshotFeed expired = new SnapshotFeed() {
            public Manifest capture(UUID key) { assertThat(key).isEqualTo(original.key()); throw new SnapshotFault(SnapshotFault.Kind.EXPIRED); }
            public Page page(Manifest m, String c, int s) { throw new AssertionError(); }
        };
        assertThat(job(expired).runOnce()).isEqualTo("EXPIRED");
        var replacement = checkpoints.startOrResume("sg", "machine", NOW);
        var feed = new Feed(manifest(0, NOW)); feed.loseCapture = true; feed.pages.put("", page(feed.manifest, List.of(), null));
        assertThat(job(feed).runOnce()).isEqualTo("UNAVAILABLE");
        assertThat(job(feed).runOnce()).isEqualTo("PUBLISHED");
        assertThat(feed.keys).containsExactly(replacement.key(), replacement.key());
        assertThat(count("snapshot_sync_run")).isEqualTo(2);
    }
    @Test void sharedAdvisoryLockPreventsAnotherReplicaMakingRequests() throws Exception {
        var feed = new Feed(manifest(0, NOW));
        try (var connection = dataSource.getConnection(); var stmt = connection.prepareStatement("SELECT pg_advisory_lock(?)")) {
            stmt.setLong(1, SnapshotSyncJob.LOCK_KEY); stmt.execute();
            try { assertThat(job(feed).runOnce()).isEqualTo("LOCKED"); assertThat(feed.keys).isEmpty(); }
            finally { try (var unlock = connection.prepareStatement("SELECT pg_advisory_unlock(?)")) { unlock.setLong(1, SnapshotSyncJob.LOCK_KEY); unlock.execute(); } }
        }
    }
    @Test void foreignAndDemoLocalRowsFailClosedBeforeSourceCalls() {
        publish(facts(A, "old", "ACTIVE")); clock.now = NOW.plusSeconds(900);
        jdbc.update("UPDATE client_profile_snapshot SET source = 'DEMO_SEED'");
        var feed = new Feed(manifest(0, clock.now));
        assertThat(job(feed).runOnce()).isEqualTo("LOCAL_STATE"); assertThat(feed.keys).isEmpty();
        jdbc.update("UPDATE client_profile_snapshot SET source = 'SYNC', legal_entity_id = 'other'");
        assertThat(job(feed).runOnce()).isEqualTo("LOCAL_STATE"); assertThat(feed.keys).isEmpty();
        assertThat(value("legal_entity_id", "client_profile_snapshot", A)).isEqualTo("other");
    }
    @Test void sameExportReplayDoesNotRenewPublicationButDifferentContentIsRejected() {
        var m = manifest(1, NOW); var run = ready(m, facts(A, "old", "ACTIVE")); publisher.publish(run.id());
        var marker = jdbc.queryForMap("SELECT * FROM snapshot_publication");
        clock.now = NOW.plusSeconds(900);
        assertThat(publisher.publish(ready(m, facts(A, "old", "ACTIVE")).id())).isFalse();
        assertThat(jdbc.queryForMap("SELECT * FROM snapshot_publication")).isEqualTo(marker);
        var conflicting = ready(m, facts(A, "new", "ACTIVE"));
        assertThatThrownBy(() -> publisher.publish(conflicting.id())).isInstanceOf(SnapshotFault.class);
        assertThat(value("owning_agent_id", "client_profile_snapshot", A)).isEqualTo("old");
    }
}

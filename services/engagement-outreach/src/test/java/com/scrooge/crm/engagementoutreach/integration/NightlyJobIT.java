package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.NADIA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.scrooge.crm.engagementoutreach.domain.job.JobRunResult;
import com.scrooge.crm.engagementoutreach.domain.membership.MembershipService;
import com.scrooge.crm.engagementoutreach.infrastructure.scheduling.NightlyEvaluationJob;
import com.scrooge.crm.engagementoutreach.support.MutableClock;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The nightly evaluation on the demo seed (spec §20.5, QA-A5). The tests run in order: they
 * share one database and build on each other (lock, then crash and resume, then six months on).
 * Batches are 20 clients here so a run has several.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"crm.outreach.demo.seed-on-startup=true", "crm.outreach.jobs.batch-size=20"})
@AutoConfigureMockMvc
@Import({TestJwt.Config.class, NightlyJobIT.MovableTime.class})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class NightlyJobIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final UUID AHMAD = UUID.fromString("5e1e0000-0000-4000-8000-000000000003");
    private static final UUID REACTIVATION = UUID.fromString("ca000000-0000-4000-8000-000000000003");
    /** Recompute calls after which the spy throws; negative means never. */
    private static final AtomicInteger FAIL_AFTER = new AtomicInteger(-1);
    private static final AtomicInteger CALLS = new AtomicInteger();

    @Autowired
    private NightlyEvaluationJob job;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private MutableClock clock;
    @Autowired
    private MeterRegistry meters;
    @Autowired
    private MockMvcTester mvc;
    @MockitoSpyBean
    private MembershipService memberships;

    private int notClosed() {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM client_profile_snapshot s LEFT JOIN engagement_state e USING (client_id)
                WHERE e.state IS NULL OR e.state <> 'CLOSED'""", Integer.class);
    }

    /** Every derived fact a run produces, as one comparable value. */
    private Map<String, Object> derivedState() {
        return jdbc.queryForMap("""
                SELECT (SELECT string_agg(client_id || ':' || state || ':' || failed_attempts_since_dormant, ','
                                          ORDER BY client_id) FROM engagement_state)                    AS engagement,
                       (SELECT string_agg(campaign_id || '/' || client_id || ':' || status || ':'
                                          || coalesce(priority_score::text, '-'), ',' ORDER BY campaign_id, client_id)
                          FROM campaign_membership)                                                     AS memberships,
                       (SELECT COUNT(*) FROM engagement_transition)                                     AS transitions
                """);
    }

    @Test
    @Order(1)
    void aSecondReplicaSkipsWhileTheLockIsHeldAndOneRunProcessesEveryone() throws Exception {
        long runsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM scheduled_job_run", Long.class);
        try (Connection other = dataSource.getConnection();
                PreparedStatement lock = other.prepareStatement("SELECT pg_advisory_lock(?)")) {
            lock.setLong(1, 0x0075_7472_6561_6368L);
            lock.execute();

            assertThat(job.run().status()).isEqualTo(JobRunResult.Status.SKIPPED_LOCKED);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM scheduled_job_run", Long.class)).isEqualTo(runsBefore);
        }

        JobRunResult run = job.run();

        assertThat(run.status()).isEqualTo(JobRunResult.Status.RAN);
        assertThat(run.processed()).isEqualTo(notClosed());
        assertThat(jdbc.queryForMap("SELECT status, processed_count FROM scheduled_job_run WHERE run_id = ?",
                run.runId())).containsEntry("status", "SUCCEEDED").containsEntry("processed_count", notClosed());
        assertThat(job.runIfDue().status()).isEqualTo(JobRunResult.Status.ALREADY_DONE);
        assertThat(meters.get("outreach.job.last_success_age").gauge().value()).isBetween(0.0, 60.0);
    }

    @Test
    @Order(2)
    void aRunThatDiesMidwayIsResumedAndEndsLikeACleanRun() {
        doAnswer(invocation -> {
            int fail = FAIL_AFTER.get();
            if (fail >= 0 && CALLS.incrementAndGet() > fail) {
                throw new IllegalStateException("replica killed");
            }
            return invocation.callRealMethod();
        }).when(memberships).recomputeForClient(any(), any());

        // Dies in the second batch: the first batch of 20 is committed, the second rolls back.
        CALLS.set(0);
        FAIL_AFTER.set(25);
        JobRunResult failed = job.run();
        FAIL_AFTER.set(-1);

        assertThat(failed.status()).isEqualTo(JobRunResult.Status.FAILED);
        assertThat(failed.processed()).isEqualTo(20);
        assertThat(jdbc.queryForMap("SELECT status, processed_count FROM scheduled_job_run WHERE run_id = ?",
                failed.runId())).containsEntry("status", "FAILED").containsEntry("processed_count", 20);

        JobRunResult resumed = job.run();

        assertThat(resumed.status()).isEqualTo(JobRunResult.Status.RAN);
        assertThat(resumed.processed()).isEqualTo(notClosed() - 20);
        Map<String, Object> afterResume = derivedState();

        JobRunResult clean = job.run();

        assertThat(clean.processed()).isEqualTo(notClosed());
        assertThat(derivedState()).isEqualTo(afterResume);
    }

    @Test
    @Order(3)
    void aRunLeftRunningByADeadReplicaIsAbandonedAndResumed() {
        UUID dead = UUID.randomUUID();
        String firstClient = jdbc.queryForObject("SELECT client_id::text FROM client_profile_snapshot ORDER BY client_id LIMIT 1",
                String.class);
        jdbc.update("""
                INSERT INTO scheduled_job_run (run_id, job_name, started_at, heartbeat_at, status, last_client_id,
                                               processed_count)
                VALUES (?, 'NIGHTLY_EVALUATION', now(), now() - interval '10 minutes', 'RUNNING', ?::uuid, 1)""",
                dead, firstClient);

        JobRunResult resumed = job.run();

        assertThat(resumed.status()).isEqualTo(JobRunResult.Status.RAN);
        assertThat(resumed.processed()).isLessThan(notClosed());
        assertThat(jdbc.queryForObject("SELECT status FROM scheduled_job_run WHERE run_id = ?", String.class, dead))
                .isEqualTo("ABANDONED");
    }

    @Test
    @Order(4)
    void onlyAnAdminCanRunItOnDemand() {
        MvcTestResult asAdmin = mvc.post().uri("/api/v1/outreach/admin/jobs/nightly-evaluation/run")
                .header("Authorization", bearer(NADIA)).exchange();

        assertThat(asAdmin).hasStatusOk();
        assertThat(asAdmin).bodyJson().extractingPath("$.status").isEqualTo("RAN");
        assertThat(mvc.post().uri("/api/v1/outreach/admin/jobs/nightly-evaluation/run")
                .header("Authorization", bearer(MAYA)).exchange()).hasStatus(403);
    }

    @Test
    @Order(5)
    void sixMonthsLaterActiveClientsHaveGoneQuiet() {
        long transitionsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM engagement_transition", Long.class);
        assertThat(state(AHMAD)).isEqualTo("ACTIVE");

        clock.advance(Duration.ofDays(183));
        JobRunResult run = job.run();

        assertThat(run.status()).isEqualTo(JobRunResult.Status.RAN);
        assertThat(state(AHMAD)).isEqualTo("QUIET");
        assertThat(jdbc.queryForMap("""
                SELECT from_state, to_state, reason_code, triggered_by FROM engagement_transition
                WHERE client_id = ? ORDER BY occurred_at DESC LIMIT 1""", AHMAD))
                .containsEntry("from_state", "ACTIVE").containsEntry("to_state", "QUIET")
                .containsEntry("reason_code", "INACTIVITY_6M").containsEntry("triggered_by", "system:evaluator");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM engagement_transition", Long.class))
                .isGreaterThan(transitionsBefore + 5);
        // Memberships follow: now quiet, Ahmad is someone to reactivate.
        assertThat(jdbc.queryForObject("SELECT status FROM campaign_membership WHERE campaign_id = ? AND client_id = ?",
                String.class, REACTIVATION, AHMAD)).isEqualTo("ELIGIBLE");
        // And every transition went into the outbox.
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM domain_event WHERE event_type = 'ENGAGEMENT_STATE_CHANGED'
                  AND actor_id = 'system:evaluator'""", Long.class))
                .isEqualTo(jdbc.queryForObject("""
                        SELECT COUNT(*) FROM engagement_transition WHERE triggered_by = 'system:evaluator'""",
                        Long.class));
    }

    private String state(UUID clientId) {
        return jdbc.queryForObject("SELECT state FROM engagement_state WHERE client_id = ?", String.class, clientId);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class MovableTime {

        @Bean
        MutableClock movableClock() {
            return new MutableClock();
        }

        @Bean
        @Primary
        Clock primaryClock(MutableClock clock) {
            return clock;
        }
    }
}

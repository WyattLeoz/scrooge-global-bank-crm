package com.scrooge.crm.engagementoutreach.infrastructure.scheduling;

import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementService;
import com.scrooge.crm.engagementoutreach.domain.job.JobName;
import com.scrooge.crm.engagementoutreach.domain.job.JobRunResult;
import com.scrooge.crm.engagementoutreach.domain.job.JobRunStatus;
import com.scrooge.crm.engagementoutreach.domain.job.NightlyEvaluationPort;
import com.scrooge.crm.engagementoutreach.domain.job.ScheduledJobRun;
import com.scrooge.crm.engagementoutreach.domain.job.ScheduledJobRunRepository;
import com.scrooge.crm.engagementoutreach.domain.membership.MembershipService;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.infrastructure.config.JobsProperties;
import com.scrooge.crm.engagementoutreach.infrastructure.config.ModeProperties;
import com.scrooge.crm.engagementoutreach.infrastructure.config.OutreachMode;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The nightly evaluation (spec §6 "when it runs", §8.5, §20.5): ages every client's engagement
 * and refreshes their memberships, because time alone moves clients from ACTIVE to QUIET to
 * DORMANT.
 *
 * <ul>
 *   <li><b>One replica at a time.</b> {@code pg_try_advisory_lock} on a connection held for the
 *       whole run. If the replica dies, Postgres ends its session and releases the lock.</li>
 *   <li><b>Resumable.</b> Clients are processed in {@code client_id} order, a batch per
 *       transaction, and each batch moves the run's {@code last_client_id}. A run that failed, or
 *       was left RUNNING by a dead replica (ABANDONED), is resumed from there by the next trigger.</li>
 *   <li><b>Triggers.</b> 02:00 SGT, then a catch-up tick every 5 minutes until 06:00 SGT, each a
 *       no-op once today's run has succeeded.</li>
 *   <li><b>Bulkhead.</b> Single-threaded, so it uses at most two connections from the shared pool
 *       (the lock and the current batch), and every batch statement has a timeout.</li>
 * </ul>
 */
@Component
@EnableConfigurationProperties(JobsProperties.class)
public class NightlyEvaluationJob implements NightlyEvaluationPort {

    /** Advisory lock key for this job; any constant unique within the database. */
    static final long LOCK_KEY = 0x0075_7472_6561_6368L;
    static final String ACTOR = "system:evaluator";
    private static final Logger LOG = LoggerFactory.getLogger(NightlyEvaluationJob.class);

    /** Clients still worth evaluating: everyone not CLOSED, after the resume point, in id order. */
    private static final String NEXT_BATCH = """
            SELECT s.client_id FROM client_profile_snapshot s
            LEFT JOIN engagement_state e ON e.client_id = s.client_id
            WHERE s.legal_entity_id = :entity AND (e.state IS NULL OR e.state <> 'CLOSED')
              AND (CAST(:after AS uuid) IS NULL OR s.client_id > :after)
            ORDER BY s.client_id
            LIMIT :size
            """;

    @org.springframework.beans.factory.annotation.Autowired
    private com.scrooge.crm.engagementoutreach.infrastructure.scope.PublishedOperationBoundary boundary;
    @org.springframework.beans.factory.annotation.Autowired
    private com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity;
    private final DataSource dataSource;
    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ScheduledJobRunRepository runs;
    private final EngagementService engagement;
    private final MembershipService memberships;
    private final BusinessCalendar calendar;
    private final JobsProperties properties;
    private final ModeProperties mode;

    public NightlyEvaluationJob(DataSource dataSource, NamedParameterJdbcTemplate jdbc, TransactionTemplate transaction,
            ScheduledJobRunRepository runs, EngagementService engagement, MembershipService memberships,
            BusinessCalendar calendar, JobsProperties properties, ModeProperties mode, MeterRegistry meters) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transaction.getTransactionManager());
        this.transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.runs = runs;
        this.engagement = engagement;
        this.memberships = memberships;
        this.calendar = calendar;
        this.properties = properties;
        this.mode = mode;
        Gauge.builder("outreach.job.last_success_age", this, NightlyEvaluationJob::secondsSinceLastSuccess)
                .description("Seconds since the nightly evaluation last succeeded; alert if over 26 hours")
                .baseUnit("seconds")
                .register(meters);
    }

    @Scheduled(cron = "0 0 2 * * *", zone = "Asia/Singapore")
    void nightly() {
        trigger();
    }

    /** Catch-up: if the 02:00 run was missed or died, any replica picks it up within 5 minutes. */
    @Scheduled(cron = "0 */5 2-5 * * *", zone = "Asia/Singapore")
    void catchUp() {
        trigger();
    }

    private void trigger() {
        if (properties.enabled()) {
            JobRunResult result = runIfDue();
            if (result.status() == JobRunResult.Status.RAN || result.status() == JobRunResult.Status.FAILED) {
                LOG.info("Nightly evaluation {}: {} clients in {}", result.status(), result.processed(), result.took());
            }
        }
    }

    /** Runs unless today's run has already succeeded. */
    public JobRunResult runIfDue() {
        Instant startOfToday = calendar.startOf(calendar.dateOf(calendar.now()));
        if (runs.existsByJobNameAndStatusAndStartedAtGreaterThanEqual(JobName.NIGHTLY_EVALUATION,
                JobRunStatus.SUCCEEDED, startOfToday)) {
            return JobRunResult.skipped(JobRunResult.Status.ALREADY_DONE);
        }
        return run();
    }

    @Override
    public Optional<JobRunResult> runOnDemand() {
        return switch (mode.mode()) {
            case DEMO -> Optional.of(run());
            case INTEGRATED -> Optional.empty();
        };
    }

    /** Runs now if this replica can take the job lock; otherwise reports SKIPPED_LOCKED. */
    public JobRunResult run() {
        try { boundary.requireFresh(); }
        catch (com.scrooge.crm.engagementoutreach.domain.scope.PublishedDataUnavailableException stale) {
            return JobRunResult.skipped(JobRunResult.Status.DEFERRED_STALE);
        }
        try (Connection lock = dataSource.getConnection()) {
            if (!advisoryLock(lock, "pg_try_advisory_lock")) {
                return JobRunResult.skipped(JobRunResult.Status.SKIPPED_LOCKED);
            }
            try {
                return runHoldingLock();
            } finally {
                advisoryLock(lock, "pg_advisory_unlock");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot use the job lock connection", e);
        }
    }

    private JobRunResult runHoldingLock() {
        Instant started = calendar.now();
        UUID resumeAfter = transaction.execute(status -> resumePoint(started));
        UUID runId = UUID.randomUUID();
        transaction.executeWithoutResult(status -> runs.save(new ScheduledJobRun(runId, JobName.NIGHTLY_EVALUATION,
                started, resumeAfter)));
        // Every client in this run is aged to the same instant.
        Instant now = started;
        UUID cursor = resumeAfter;
        int processed = 0;
        try {
            List<UUID> batch;
            while (!(batch = nextBatch(cursor)).isEmpty()) {
                List<UUID> clients = batch;
                int done = processed + clients.size();
                UUID last = clients.getLast();
                transaction.executeWithoutResult(status -> {
                    jdbc.getJdbcTemplate().execute(
                            "SET LOCAL statement_timeout = " + properties.statementTimeout().toMillis());
                    for (UUID clientId : clients) {
                        engagement.refresh(clientId, now, ACTOR, null);
                        memberships.recomputeForClient(clientId, now);
                    }
                    runs.findById(runId).orElseThrow().heartbeat(last, done, calendar.now());
                });
                cursor = last;
                processed = done;
            }
            transaction.executeWithoutResult(status -> runs.findById(runId).orElseThrow().succeed(calendar.now()));
            return new JobRunResult(JobRunResult.Status.RAN, runId, processed,
                    Duration.between(started, calendar.now()));
        } catch (RuntimeException e) {
            LOG.error("Nightly evaluation failed after {} clients; the next trigger resumes it", processed, e);
            transaction.executeWithoutResult(status -> runs.findById(runId).orElseThrow()
                    .fail(calendar.now(), e.getClass().getSimpleName()));
            return new JobRunResult(JobRunResult.Status.FAILED, runId, processed,
                    Duration.between(started, calendar.now()));
        }
    }

    /**
     * Where to start: after the last client of today's latest run, if that run did not finish.
     * We hold the lock, so a run still marked RUNNING has nobody running it; it is marked
     * ABANDONED. A run from an earlier day is never resumed: ageing starts again from the top.
     */
    private UUID resumePoint(Instant now) {
        Instant startOfToday = calendar.startOf(calendar.dateOf(now));
        Optional<ScheduledJobRun> latest = runs.findFirstByJobNameOrderByStartedAtDesc(JobName.NIGHTLY_EVALUATION)
                .filter(run -> !run.getStartedAt().isBefore(startOfToday));
        if (latest.isEmpty() || latest.get().getStatus() == JobRunStatus.SUCCEEDED) {
            return null;
        }
        ScheduledJobRun unfinished = latest.get();
        if (unfinished.getStatus() == JobRunStatus.RUNNING) {
            unfinished.abandon(now);
        }
        LOG.info("Resuming nightly evaluation after client {} ({} {})", unfinished.getLastClientId(),
                unfinished.getStatus(), unfinished.getRunId());
        return unfinished.getLastClientId();
    }

    private List<UUID> nextBatch(UUID after) {
        return jdbc.queryForList(NEXT_BATCH, new MapSqlParameterSource()
                .addValue("after", after, Types.OTHER)
                .addValue("size", properties.batchSize()).addValue("entity", entity.entity()), UUID.class);
    }

    private Double secondsSinceLastSuccess() {
        return runs.findFirstByJobNameAndStatusOrderByFinishedAtDesc(JobName.NIGHTLY_EVALUATION, JobRunStatus.SUCCEEDED)
                .map(run -> (double) Duration.between(run.getFinishedAt(), calendar.now()).toSeconds())
                .orElse(Double.NaN);
    }

    private static boolean advisoryLock(Connection connection, String function) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT " + function + "(?)")) {
            statement.setLong(1, LOCK_KEY);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }
}

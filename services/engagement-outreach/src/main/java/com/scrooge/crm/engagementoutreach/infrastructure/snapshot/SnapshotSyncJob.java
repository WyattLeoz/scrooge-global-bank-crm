package com.scrooge.crm.engagementoutreach.infrastructure.snapshot;

import com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed;
import com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFault;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.infrastructure.config.*;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;

/** One integrated-mode worker across replicas, with durable recovery at every network boundary. */
public class SnapshotSyncJob {
    private static final Logger LOG = LoggerFactory.getLogger(SnapshotSyncJob.class);
    private enum Stage { CONNECT, LOCK, LOCAL_CHECK, CAPTURE, DOWNLOAD, STAGING, PUBLISH }
    private static final class Progress { Stage stage = Stage.CONNECT; }
    public static final long LOCK_KEY = 0x534e415053594e43L;
    public static final int PAGE_SIZE = 100;
    private final DataSource dataSource;
    private final SnapshotCheckpoints checkpoints;
    private final SnapshotPublisher publisher;
    private final Supplier<SnapshotFeed> feed;
    private final ModeProperties mode;
    private final SnapshotSyncProperties config;
    private final IntegrationProperties integration;
    private final BusinessCalendar calendar;
    private final MeterRegistry meters;
    private final AtomicBoolean running = new AtomicBoolean();
    private final ExecutorService executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), Thread.ofPlatform().daemon(true).name("snapshot-sync-", 0).factory());

    public SnapshotSyncJob(DataSource dataSource, SnapshotCheckpoints checkpoints, SnapshotPublisher publisher,
            Supplier<SnapshotFeed> feed, ModeProperties mode, SnapshotSyncProperties config,
            IntegrationProperties integration, BusinessCalendar calendar, MeterRegistry meters) {
        this.dataSource = dataSource; this.checkpoints = checkpoints; this.publisher = publisher; this.feed = feed;
        this.mode = mode; this.config = config; this.integration = integration; this.calendar = calendar; this.meters = meters;
        Gauge.builder("outreach.snapshot.source.age", this, SnapshotSyncJob::sourceAgeSeconds).register(meters);
        Gauge.builder("outreach.snapshot.staged.clients", checkpoints, c -> c.jdbc().queryForObject(
                "SELECT count(*) FROM snapshot_sync_client", Double.class)).register(meters);
        Gauge.builder("outreach.snapshot.staged.pages", checkpoints, c -> c.jdbc().queryForObject(
                "SELECT count(*) FROM snapshot_sync_page", Double.class)).register(meters);
        Gauge.builder("outreach.snapshot.last.success", checkpoints, c -> {
            var times = c.jdbc().queryForList("SELECT published_at FROM snapshot_publication", java.time.OffsetDateTime.class);
            return times.isEmpty() ? Double.NaN : times.getFirst().toEpochSecond();
        }).register(meters);
        for (String phase : java.util.List.of("CREATE", "DOWNLOAD", "READY"))
            Gauge.builder("outreach.snapshot.runs.current", checkpoints, c -> c.jdbc().queryForObject(
                    "SELECT count(*) FROM snapshot_sync_run WHERE phase = ?", Double.class, phase))
                    .tag("phase", phase).register(meters);
    }
    @EventListener(ApplicationReadyEvent.class)
    public void ready() { submit(); }
    @Scheduled(fixedDelay = 60000, initialDelay = 1000)
    public void catchUp() { submit(); }
    private void submit() {
        if (!config.enabled() || mode.mode() != OutreachMode.INTEGRATED || !running.compareAndSet(false, true)) return;
        try { executor.submit(() -> { try { runOnce(); } finally { running.set(false); } }); }
        catch (RejectedExecutionException e) { running.set(false); }
    }
    @jakarta.annotation.PreDestroy
    public void close() { executor.shutdownNow(); }

    public String runOnce() {
        if (!config.enabled() || mode.mode() != OutreachMode.INTEGRATED) return "DISABLED";
        String result;
        var progress = new Progress();
        long start = System.nanoTime();
        try (Connection lock = dataSource.getConnection()) {
            progress.stage = Stage.LOCK;
            if (!advisory(lock, "pg_try_advisory_lock")) return "LOCKED";
            try { result = synchronize(lock, progress); }
            finally { if (!lock.isClosed()) advisory(lock, "pg_advisory_unlock"); }
        } catch (RuntimeException | SQLException failure) { result = "UNAVAILABLE"; }
        if (!java.util.Set.of("PUBLISHED", "REPLAYED", "NOT_DUE", "CHECKPOINTED").contains(result)) {
            // Never pass exception messages/causes to the logger: JDBC and HTTP errors can
            // contain credentials, source facts or customer content. These fields are bounded.
            LOG.warn("Outreach snapshot sync diagnostic={} stage={} outcome={}",
                    java.util.UUID.randomUUID(), progress.stage, result);
        } else if (result.equals("PUBLISHED") || result.equals("REPLAYED")) {
            LOG.info("Outreach snapshot sync stage={} outcome={}", progress.stage, result);
        }
        meters.counter("outreach.snapshot.runs", "result", result).increment();
        meters.timer("outreach.snapshot.duration").record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        return result;
    }
    private String synchronize(Connection lock, Progress progress) throws SQLException {
        progress.stage = Stage.LOCAL_CHECK;
        integration.requireComplete();
        String entity = integration.legalEntityId(), caller = integration.clientId();
        SnapshotCheckpoints.Run run = null;
        try {
            checkpoints.requireLocal(entity, caller);
            int open = checkpoints.jdbc().queryForObject("SELECT count(*) FROM snapshot_sync_run WHERE phase IN ('CREATE','DOWNLOAD','READY')", Integer.class);
            var last = checkpoints.jdbc().queryForList("SELECT published_at FROM snapshot_publication", java.time.OffsetDateTime.class);
            if (open == 0 && !last.isEmpty() && calendar.now().isBefore(last.getFirst().toInstant().plus(Duration.ofMinutes(15)))) return "NOT_DUE";
            run = checkpoints.startOrResume(entity, caller, calendar.now());
            long deadline = System.nanoTime() + Duration.ofMinutes(2).toNanos();
            if (run.phase().equals("CREATE")) {
                progress.stage = Stage.CAPTURE;
                validConnection(lock);
                run = checkpoints.acceptManifest(run, feed.get().capture(run.key()), calendar.now());
            }
            while (run.phase().equals("DOWNLOAD") && System.nanoTime() < deadline) {
                progress.stage = Stage.DOWNLOAD;
                validConnection(lock);
                run.manifest().validate(entity, calendar.now());
                var page = feed.get().page(run.manifest(), run.cursor(), PAGE_SIZE);
                validConnection(lock);
                progress.stage = Stage.STAGING;
                run = checkpoints.stage(run, page, PAGE_SIZE, calendar.now());
            }
            if (run.phase().equals("READY")) {
                progress.stage = Stage.PUBLISH;
                validConnection(lock);
                return publisher.publish(run.id()) ? "PUBLISHED" : "REPLAYED";
            }
            return "CHECKPOINTED";
        } catch (SnapshotFault fault) {
            if (run != null) {
                if (fault.kind() == SnapshotFault.Kind.EXPIRED || fault.kind() == SnapshotFault.Kind.STALE)
                    checkpoints.abandonAndReplace(run, calendar.now(), fault.kind().name());
                else if (fault.kind() == SnapshotFault.Kind.INVALID)
                    checkpoints.reject(run, calendar.now(), fault.kind().name());
            }
            return fault.kind().name();
        }
    }
    private static void validConnection(Connection connection) throws SQLException {
        if (!connection.isValid(1)) throw new SnapshotFault(SnapshotFault.Kind.UNAVAILABLE);
    }
    private static boolean advisory(Connection connection, String function) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT " + function + "(?)")) {
            statement.setLong(1, LOCK_KEY);
            try (var result = statement.executeQuery()) { return result.next() && result.getBoolean(1); }
        }
    }
    private double sourceAgeSeconds() {
        var manifests = checkpoints.jdbc().queryForList("SELECT manifest::text FROM snapshot_publication", String.class);
        if (manifests.isEmpty()) return Double.NaN;
        var manifest = checkpoints.mapper().readValue(manifests.getFirst(), SnapshotFeed.Manifest.class);
        return Duration.between(manifest.capturedAt(), calendar.now()).toSeconds();
    }
}

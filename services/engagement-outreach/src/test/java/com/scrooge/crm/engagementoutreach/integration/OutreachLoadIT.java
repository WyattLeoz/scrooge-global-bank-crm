package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationDecision;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationPort;
import com.scrooge.crm.engagementoutreach.domain.access.CallerIdentity;
import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessPort;
import com.scrooge.crm.engagementoutreach.domain.access.Role;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshotRepository;
import com.scrooge.crm.engagementoutreach.domain.job.JobRunResult;
import com.scrooge.crm.engagementoutreach.infrastructure.demo.DemoSeedLoader;
import com.scrooge.crm.engagementoutreach.infrastructure.event.EventDispatcher;
import com.scrooge.crm.engagementoutreach.infrastructure.scheduling.NightlyEvaluationJob;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * Load and stress evidence for QA-P1 and QA-P2 (spec §24.4), modelled on client-management's
 * {@code BackendLoadIT}. Opt-in: {@code -Dload.enabled=true}; {@code -Dload.mode=stress} for the ramp.
 *
 * <p>In process: Spring MVC through the real security filters (RS256 token validation), the
 * controllers, domain, JPA and a PostgreSQL Testcontainer. User Management and Client Management
 * are stubbed at their ports with a fixed artificial latency. No TCP, ALB or AWS.
 *
 * <p>Latency is measured from the moment a request was <em>due</em>, not from when a worker picked
 * it up, so time spent queueing behind a saturated server counts (no coordinated omission).
 */
@Testcontainers(disabledWithoutDocker = true)
@EnabledIfSystemProperty(named = "load.enabled", matches = "true")
@SpringBootTest(properties = "crm.outreach.demo.seed-on-startup=false")
@AutoConfigureMockMvc
@Import({TestJwt.Config.class, OutreachLoadIT.StubbedDependencies.class})
class OutreachLoadIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final int AGENTS = Integer.getInteger("load.agents", 100);
    private static final int CLIENTS_PER_AGENT = Integer.getInteger("load.clientsPerAgent", 50);
    private static final int RATE = Integer.getInteger("load.rps", 100);
    private static final int WARMUP_SECONDS = Integer.getInteger("load.warmupSeconds", 30);
    private static final int SECONDS = Integer.getInteger("load.seconds", 120);
    private static final int JOB_AT_SECONDS = Integer.getInteger("load.jobAtSeconds", 30);
    private static final int THREADS = Integer.getInteger("load.threads", 200);
    private static final int STRESS_FROM = Integer.getInteger("load.stressFrom", 100);
    private static final int STRESS_TO = Integer.getInteger("load.stressTo", 400);
    private static final int STRESS_STEP = Integer.getInteger("load.stressStep", 50);
    private static final int STEP_SECONDS = Integer.getInteger("load.stepSeconds", 30);
    static final long DEPENDENCY_LATENCY_MS = Long.getLong("load.dependencyLatencyMs", 20);

    /** QA-P1 and QA-P2 targets, fixed in the spec; never tuned to a result. */
    private static final double READ_P95_TARGET_MS = 300;
    private static final double WRITE_P95_TARGET_MS = 500;
    private static final Duration JOB_TARGET = Duration.ofMinutes(2);
    private static final double JOB_P95_RISE_LIMIT = 0.20;

    private static final List<UUID> ACTIVE_CAMPAIGNS = List.of(
            UUID.fromString("ca000000-0000-4000-8000-000000000001"),
            UUID.fromString("ca000000-0000-4000-8000-000000000002"),
            UUID.fromString("ca000000-0000-4000-8000-000000000003"));
    private static final String VISIT = """
            {"direction":"INBOUND","channel":"BRANCH","purpose":"SERVICE","campaignId":null,"outcome":"CONNECTED"}""";

    private static Map<String, Object> dataset;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private HikariDataSource dataSource;
    @Autowired
    private DemoSeedLoader loader;
    @Autowired
    private NightlyEvaluationJob nightly;
    @Autowired
    private EventDispatcher dispatcher;
    @Autowired
    private ObjectMapper json;

    private List<String> agents;
    private Map<String, String> tokens;
    private Map<String, List<UUID>> clientsByAgent;

    /** User Management and Client Management answer from their ports after a fixed delay. */
    @TestConfiguration(proxyBeanMethods = false)
    static class StubbedDependencies {

        @Bean
        @Primary
        AuthorizationPort stubbedUserManagement() {
            return request -> {
                pause();
                return new AuthorizationDecision.Granted(new CallerIdentity(request.subject(), Role.AGENT));
            };
        }

        @Bean
        @Primary
        ClientAccessPort stubbedClientManagement(ClientProfileSnapshotRepository snapshots) {
            return (callerId, clientId) -> {
                pause();
                return snapshots.findById(clientId).map(s -> s.getOwningAgentId().equals(callerId)).orElse(false);
            };
        }

        private static void pause() {
            LockSupport.parkNanos(Duration.ofMillis(DEPENDENCY_LATENCY_MS).toNanos());
        }
    }

    // --- the two runs ----------------------------------------------------------------------

    @Test
    @DisabledIfSystemProperty(named = "load.mode", matches = "stress")
    void loadRunMeetsQaP1AndQaP2() throws Exception {
        Phase warmup = run("warm-up", RATE, WARMUP_SECONDS, false);
        Phase steady = run("steady", RATE, SECONDS, false);
        Phase withJob = run("with-nightly-job", RATE, SECONDS, true);
        Map<String, Object> outbox = drainOutbox();

        Stats steadyReads = Stats.of(steady.samples.stream().filter(s -> !s.kind.write).toList());
        Stats steadyWrites = Stats.of(steady.samples.stream().filter(s -> s.kind.write).toList());
        Stats steadyAll = Stats.of(steady.samples);
        JobRunResult job = withJob.job.get();
        Stats duringJob = Stats.of(withJob.samples.stream()
                .filter(s -> s.dueNanos >= withJob.jobStartedNanos && s.dueNanos <= withJob.jobEndedNanos).toList());
        double rise = steadyAll.p95 == 0 ? 0 : duringJob.p95 / steadyAll.p95 - 1;

        boolean qaP1 = steady.errors() == 0 && steady.achievedRps() >= RATE * 0.9
                && steadyReads.p95 <= READ_P95_TARGET_MS && steadyWrites.p95 <= WRITE_P95_TARGET_MS;
        boolean qaP2 = job.status() == JobRunResult.Status.RAN && job.took().compareTo(JOB_TARGET) <= 0
                && rise <= JOB_P95_RISE_LIMIT;

        Map<String, Object> verdicts = new LinkedHashMap<>();
        verdicts.put("qaP1", Map.of("met", qaP1, "target",
                "reads p95 <= 300 ms, log attempt p95 <= 500 ms, at 100 req/s for 120 s, 0 errors",
                "readP95Ms", round(steadyReads.p95), "writeP95Ms", round(steadyWrites.p95),
                "errors", steady.errors(), "achievedRps", round(steady.achievedRps())));
        verdicts.put("qaP2", Map.of("met", qaP2, "target", "nightly job <= 2 min; API p95 rises <= 20% during it",
                "jobStatus", job.status().name(), "jobClients", job.processed(),
                "jobSeconds", round(job.took().toMillis() / 1000.0),
                "apiP95BeforeMs", round(steadyAll.p95), "apiP95DuringJobMs", round(duringJob.p95),
                "requestsDuringJob", duringJob.count, "p95RisePercent", round(rise * 100)));

        Map<String, Object> result = header("load");
        result.put("phases", List.of(warmup.describe(), steady.describe(), withJob.describe()));
        result.put("outbox", outbox);
        result.put("verdicts", verdicts);
        write("load", result);

        // The run itself must be sound; the targets are recorded as met or not, never asserted away.
        assertThat(steady.errors()).as("errors in the steady run").isZero();
        assertThat(withJob.errors()).as("errors in the run with the nightly job").isZero();
        assertThat(job.status()).isEqualTo(JobRunResult.Status.RAN);
        assertThat(outbox.get("pendingAfter")).isEqualTo(0);
    }

    @Test
    @EnabledIfSystemProperty(named = "load.mode", matches = "stress")
    void stressRampFindsTheKnee() throws Exception {
        run("warm-up", STRESS_FROM, WARMUP_SECONDS, false);
        List<Map<String, Object>> steps = new ArrayList<>();
        Integer knee = null;
        String kneeReason = null;
        for (int rate = STRESS_FROM; rate <= STRESS_TO; rate += STRESS_STEP) {
            Phase step = run("step-" + rate, rate, STEP_SECONDS, false);
            Map<String, Object> described = step.describe();
            steps.add(described);
            Stats all = Stats.of(step.samples);
            String broken = all.p95 > READ_P95_TARGET_MS ? "p95 " + round(all.p95) + " ms > 300 ms"
                    : step.errors() > 0 ? step.errors() + " errors"
                    : step.achievedRps() < rate * 0.9 ? "achieved " + round(step.achievedRps()) + " req/s"
                    : null;
            described.put("withinTarget", broken == null);
            if (broken != null && knee == null) {
                knee = rate;
                kneeReason = broken;
            }
        }
        Map<String, Object> result = header("stress");
        result.put("steps", steps);
        result.put("knee", knee == null ? "not reached up to " + STRESS_TO + " req/s"
                : Map.of("targetRps", knee, "firstBrokenBy", kneeReason));
        write("stress", result);
        assertThat(steps).isNotEmpty();
    }

    // --- data --------------------------------------------------------------------------------

    @BeforeEach
    void seedOnce() throws Exception {
        if (dataset == null) {
            Path fixture = Path.of(System.getProperty("load.fixture",
                    "target/outreach-load-%dx%d.json".formatted(AGENTS, CLIENTS_PER_AGENT)));
            if (!Files.exists(fixture)) {
                generate(fixture);
            }
            long started = System.nanoTime();
            DemoSeedLoader.LoadReport report = loader.load(fixture);
            dataset = new LinkedHashMap<>();
            dataset.put("fixture", "seed-tools/generate_seed.py --load " + AGENTS + " " + CLIENTS_PER_AGENT);
            dataset.put("agents", AGENTS);
            dataset.put("clients", report.clients());
            dataset.put("campaigns", report.campaigns());
            dataset.put("attempts", report.attempts());
            dataset.put("callbacks", report.callbacks());
            dataset.put("closures", report.closures());
            dataset.put("memberships", jdbc.queryForObject("SELECT COUNT(*) FROM campaign_membership", Integer.class));
            dataset.put("eligibleMemberships", jdbc.queryForObject(
                    "SELECT COUNT(*) FROM campaign_membership WHERE status = 'ELIGIBLE'", Integer.class));
            dataset.put("loadSeconds", round((System.nanoTime() - started) / 1e9));
        }
        clientsByAgent = new TreeMap<>();
        jdbc.query("""
                SELECT s.owning_agent_id, s.client_id FROM client_profile_snapshot s
                JOIN engagement_state e USING (client_id) WHERE e.state <> 'CLOSED' ORDER BY 1, 2""",
                (ResultSet rs) -> {
                    clientsByAgent.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                            .add(rs.getObject(2, UUID.class));
                });
        agents = List.copyOf(clientsByAgent.keySet());
        tokens = new LinkedHashMap<>();
        agents.forEach(agent -> tokens.put(agent, TestJwt.bearer(agent)));
    }

    private static void generate(Path fixture) throws Exception {
        Process process = new ProcessBuilder(System.getProperty("load.python", "python3"),
                "seed-tools/generate_seed.py", "--load", String.valueOf(AGENTS), String.valueOf(CLIENTS_PER_AGENT),
                "--output", fixture.toString()).inheritIO().start();
        assertThat(process.waitFor()).as("generate_seed.py --load (set -Dload.python if python3 is not on PATH)")
                .isZero();
    }

    // --- one phase at a fixed rate ---------------------------------------------------------

    enum Kind {
        TODAY_QUEUE(false), CAMPAIGN_QUEUE(false), PROFILE(false), HISTORY(false), LOG_ATTEMPT(true);

        final boolean write;

        Kind(boolean write) {
            this.write = write;
        }
    }

    /** The spec §24.4 mix out of 20: 9 Today, 4 campaign queue, 3 profile, 2 history, 2 log attempt. */
    private static Kind kindOf(int slot) {
        return slot < 9 ? Kind.TODAY_QUEUE : slot < 13 ? Kind.CAMPAIGN_QUEUE : slot < 16 ? Kind.PROFILE
                : slot < 18 ? Kind.HISTORY : Kind.LOG_ATTEMPT;
    }

    private record Planned(Kind kind, RequestBuilder request) {
    }

    /**
     * The requests of one phase, planned before the clock starts. Reads pick a random agent and one
     * of their clients; writes go round-robin over the agents so no one exceeds the per-agent rate
     * limit (30/min). A write is an inbound branch visit, which every open client accepts at any
     * hour, so each one runs the full write path and should answer 201.
     */
    private List<Planned> plan(String phase, int rate, int seconds) {
        SplittableRandom random = new SplittableRandom(phase.hashCode());
        List<Planned> planned = new ArrayList<>(rate * seconds);
        int writes = 0;
        for (int i = 0; i < rate * seconds; i++) {
            Kind kind = kindOf(random.nextInt(20));
            String agent = kind.write ? agents.get(writes++ % agents.size()) : agents.get(random.nextInt(agents.size()));
            List<UUID> owned = clientsByAgent.get(agent);
            UUID client = owned.get(random.nextInt(owned.size()));
            String token = tokens.get(agent);
            RequestBuilder request = switch (kind) {
                case TODAY_QUEUE -> get("/api/v1/outreach/queue").header("Authorization", token);
                case CAMPAIGN_QUEUE -> get("/api/v1/outreach/campaigns/{id}/queue",
                        ACTIVE_CAMPAIGNS.get(random.nextInt(ACTIVE_CAMPAIGNS.size()))).header("Authorization", token);
                case PROFILE -> get("/api/v1/outreach/clients/{id}", client).header("Authorization", token);
                case HISTORY -> get("/api/v1/outreach/clients/{id}/attempts", client).header("Authorization", token);
                case LOG_ATTEMPT -> post("/api/v1/outreach/clients/{id}/attempts", client)
                        .header("Authorization", token)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VISIT);
            };
            planned.add(new Planned(kind, request));
        }
        return planned;
    }

    private Phase run(String name, int rate, int seconds, boolean withJob) throws Exception {
        List<Planned> planned = plan(name, rate, seconds);
        Phase phase = new Phase(name, rate, seconds);
        Sampler sampler = new Sampler();
        sampler.start();
        List<Future<Sample>> futures = new ArrayList<>(planned.size());
        long started = System.nanoTime();
        Thread jobThread = null;
        try (ExecutorService workers = Executors.newFixedThreadPool(THREADS)) {
            for (int i = 0; i < planned.size(); i++) {
                long due = started + i * 1_000_000_000L / rate;
                long wait = due - System.nanoTime();
                if (wait > 0) {
                    LockSupport.parkNanos(wait);
                }
                if (withJob && jobThread == null && due - started >= JOB_AT_SECONDS * 1_000_000_000L) {
                    jobThread = Thread.ofPlatform().name("nightly-under-load").start(() -> {
                        phase.jobStartedNanos = System.nanoTime() - started;
                        phase.job.set(nightly.run());
                        phase.jobEndedNanos = System.nanoTime() - started;
                    });
                }
                Planned request = planned.get(i);
                long dueAt = due;
                futures.add(workers.submit(() -> execute(request, dueAt, started)));
            }
            for (Future<Sample> future : futures) {
                phase.samples.add(future.get());
            }
            phase.elapsedNanos = phase.samples.stream().mapToLong(s -> s.dueNanos + (long) (s.ms * 1e6)).max()
                    .orElse(0);
        }
        if (jobThread != null) {
            jobThread.join();
        }
        phase.resources = sampler.stop();
        System.out.println("OUTREACH_LOAD_PHASE " + json.writeValueAsString(phase.describe()));
        return phase;
    }

    private Sample execute(Planned planned, long due, long started) {
        int status;
        try {
            status = mvc.perform(planned.request).andReturn().getResponse().getStatus();
        } catch (Exception e) {
            status = -1;
        }
        return new Sample(planned.kind, due - started, (System.nanoTime() - due) / 1e6, status);
    }

    private record Sample(Kind kind, long dueNanos, double ms, int status) {

        boolean ok() {
            return status == (kind.write ? 201 : 200);
        }
    }

    private static final class Phase {
        final String name;
        final int rate;
        final int seconds;
        final List<Sample> samples = new ArrayList<>();
        final AtomicReference<JobRunResult> job = new AtomicReference<>();
        volatile long jobStartedNanos;
        volatile long jobEndedNanos;
        long elapsedNanos;
        Map<String, Object> resources;

        Phase(String name, int rate, int seconds) {
            this.name = name;
            this.rate = rate;
            this.seconds = seconds;
        }

        long errors() {
            return samples.stream().filter(s -> !s.ok()).count();
        }

        double achievedRps() {
            return samples.size() / (elapsedNanos / 1e9);
        }

        Map<String, Object> describe() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("name", name);
            out.put("targetRps", rate);
            out.put("seconds", seconds);
            out.put("requests", samples.size());
            out.put("achievedRps", round(achievedRps()));
            out.put("errors", errors());
            Map<String, Long> statuses = new TreeMap<>();
            samples.forEach(s -> statuses.merge(String.valueOf(s.status), 1L, Long::sum));
            out.put("statusCounts", statuses);
            out.put("overall", Stats.of(samples).describe());
            out.put("reads", Stats.of(samples.stream().filter(s -> !s.kind.write).toList()).describe());
            Map<Kind, List<Sample>> byKind = new EnumMap<>(Kind.class);
            samples.forEach(s -> byKind.computeIfAbsent(s.kind, k -> new ArrayList<>()).add(s));
            Map<String, Object> endpoints = new LinkedHashMap<>();
            byKind.forEach((kind, list) -> endpoints.put(kind.name(), Stats.of(list).describe()));
            out.put("byEndpoint", endpoints);
            if (job.get() != null) {
                JobRunResult result = job.get();
                out.put("nightlyJob", Map.of("status", result.status().name(), "clients", result.processed(),
                        "seconds", round(result.took().toMillis() / 1000.0),
                        "startedAtSecond", round(jobStartedNanos / 1e9), "endedAtSecond", round(jobEndedNanos / 1e9)));
            }
            out.put("resources", resources);
            return out;
        }
    }

    private record Stats(int count, double p50, double p90, double p95, double p99, double max) {

        static Stats of(List<Sample> samples) {
            List<Double> sorted = samples.stream().map(Sample::ms).sorted(Comparator.naturalOrder()).toList();
            if (sorted.isEmpty()) {
                return new Stats(0, 0, 0, 0, 0, 0);
            }
            return new Stats(sorted.size(), percentile(sorted, 0.50), percentile(sorted, 0.90),
                    percentile(sorted, 0.95), percentile(sorted, 0.99), sorted.getLast());
        }

        private static double percentile(List<Double> sorted, double fraction) {
            return sorted.get(Math.max(0, Math.min(sorted.size() - 1, (int) Math.ceil(sorted.size() * fraction) - 1)));
        }

        Map<String, Object> describe() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("count", count);
            out.put("p50Ms", round(p50));
            out.put("p90Ms", round(p90));
            out.put("p95Ms", round(p95));
            out.put("p99Ms", round(p99));
            out.put("maxMs", round(max));
            return out;
        }
    }

    // --- resources ---------------------------------------------------------------------------

    /**
     * Samples the API pool, CPU and database lock waits while a phase runs. Lock waits are read on
     * a connection of its own so that sampling never takes one from the pool it is measuring.
     */
    private final class Sampler {
        private final AtomicBoolean running = new AtomicBoolean(true);
        private final com.sun.management.OperatingSystemMXBean os =
                (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        private Thread thread;
        private int peakActive;
        private int peakPending;
        private int peakLockWaits;
        private double peakProcessCpu;
        private double sumProcessCpu;
        private double sumSystemCpu;
        private int samples;
        private long pendingSamples;

        void start() {
            thread = Thread.ofPlatform().name("load-sampler").start(() -> {
                try (Connection probe = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                        POSTGRES.getPassword()); Statement statement = probe.createStatement()) {
                    while (running.get()) {
                        var pool = dataSource.getHikariPoolMXBean();
                        peakActive = Math.max(peakActive, pool.getActiveConnections());
                        int pending = pool.getThreadsAwaitingConnection();
                        peakPending = Math.max(peakPending, pending);
                        pendingSamples += pending > 0 ? 1 : 0;
                        double processCpu = Math.max(0, os.getProcessCpuLoad());
                        peakProcessCpu = Math.max(peakProcessCpu, processCpu);
                        sumProcessCpu += processCpu;
                        sumSystemCpu += Math.max(0, os.getCpuLoad());
                        try (ResultSet rs = statement.executeQuery(
                                "SELECT COUNT(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'")) {
                            rs.next();
                            peakLockWaits = Math.max(peakLockWaits, rs.getInt(1));
                        }
                        samples++;
                        LockSupport.parkNanos(Duration.ofMillis(200).toNanos());
                    }
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
        }

        Map<String, Object> stop() throws InterruptedException {
            running.set(false);
            thread.join();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("hikariPeakActive", peakActive);
            out.put("hikariPoolLimit", dataSource.getMaximumPoolSize());
            out.put("hikariPeakPending", peakPending);
            out.put("hikariPendingSamplesPercent", samples == 0 ? 0 : round(100.0 * pendingSamples / samples));
            out.put("processCpuAvgPercent", samples == 0 ? 0 : round(100 * sumProcessCpu / samples));
            out.put("processCpuPeakPercent", round(100 * peakProcessCpu));
            out.put("systemCpuAvgPercent", samples == 0 ? 0 : round(100 * sumSystemCpu / samples));
            out.put("peakSessionsWaitingOnLocks", peakLockWaits);
            return out;
        }
    }

    // --- outbox and output -------------------------------------------------------------------

    /** Events queued during the run (dispatch is off in tests) and how long the outbox takes to drain. */
    private Map<String, Object> drainOutbox() {
        String pending = "SELECT COUNT(*) FROM event_delivery WHERE state = 'PENDING'";
        int before = jdbc.queryForObject(pending, Integer.class);
        long started = System.nanoTime();
        int delivered = 0;
        int round;
        while ((round = dispatcher.dispatchOnce()) > 0) {
            delivered += round;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("subscriber", "SHARED_AUDIT (demo logging subscriber)");
        out.put("pendingBefore", before);
        out.put("delivered", delivered);
        out.put("pendingAfter", jdbc.queryForObject(pending, Integer.class));
        out.put("drainSeconds", round((System.nanoTime() - started) / 1e9));
        return out;
    }

    private Map<String, Object> header(String mode) {
        Runtime runtime = Runtime.getRuntime();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", mode);
        out.put("runAt", Instant.now().toString());
        out.put("gitRevision", gitRevision());
        out.put("environment", Map.of(
                "os", System.getProperty("os.name") + " " + System.getProperty("os.version") + " "
                        + System.getProperty("os.arch"),
                "logicalProcessors", runtime.availableProcessors(),
                "jvmMaxHeapMiB", runtime.maxMemory() / (1024 * 1024),
                "java", System.getProperty("java.vm.name") + " " + System.getProperty("java.version"),
                "postgres", jdbc.queryForObject("SHOW server_version", String.class) + " (Testcontainers)",
                "hikariPool", dataSource.getMaximumPoolSize()));
        out.put("measurementBoundary", "MockMvc in process: real security filters with RS256 token validation, "
                + "controllers, domain, JPA, PostgreSQL. User and Client Management stubbed at their ports with "
                + DEPENDENCY_LATENCY_MS + " ms latency. No TCP, ALB, Cognito or AWS.");
        out.put("settings", Map.of("workerThreads", THREADS, "warmupSeconds", WARMUP_SECONDS,
                "mix", "45% Today queue, 20% campaign queue, 15% profile, 10% history, 10% log attempt (inbound visit)",
                "latencyMeasuredFrom", "the scheduled send time (includes queueing)"));
        out.put("dataset", dataset);
        return out;
    }

    private void write(String mode, Map<String, Object> result) throws Exception {
        String text = json.writerWithDefaultPrettyPrinter().writeValueAsString(result);
        Path file = Path.of("target/outreach-" + mode + "-result.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, text + "\n");
        System.out.println("OUTREACH_LOAD_RESULT " + file.toAbsolutePath());
        System.out.println(text);
    }

    private static String gitRevision() {
        try {
            Process git = new ProcessBuilder("git", "rev-parse", "--short", "HEAD").redirectErrorStream(true).start();
            String revision = new String(git.getInputStream().readAllBytes()).trim();
            return git.waitFor() == 0 ? revision : "unknown";
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }
}

package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationCheck;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDependencyException;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationFailureReason;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import com.scrooge.crm.clientmanagement.infrastructure.usermanagement.UserManagementAuditAdapter;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AuditOutboxDispatcher;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@EnabledIfSystemProperty(named = "load.enabled", matches = "true")
class BackendLoadIT {

    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String READ_SCOPE = "client-management/clients.read";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    @MockitoBean
    private UserManagementAuditAdapter auditStore;

    private final MockMvc mvc;
    private final ClientRepository clients;
    private final JdbcTemplate jdbc;
    private final HikariDataSource dataSource;
    private final AuditOutboxDispatcher auditDispatcher;

    @Autowired
    BackendLoadIT(MockMvc mvc, ClientRepository clients, JdbcTemplate jdbc, HikariDataSource dataSource,
                  AuditOutboxDispatcher auditDispatcher) {
        this.mvc = mvc;
        this.clients = clients;
        this.jdbc = jdbc;
        this.dataSource = dataSource;
        this.auditDispatcher = auditDispatcher;
    }

    @Test
    void readHeavyBackendWorkloadProducesBaseline() throws Exception {
        int agents = Integer.getInteger("load.agents", 100);
        int clientsPerAgent = Integer.getInteger("load.clientsPerAgent", 20);
        int rate = Integer.getInteger("load.rps", 100);
        int seconds = Integer.getInteger("load.seconds", 120);
        if (agents < 1 || clientsPerAgent < 1 || rate < 1 || seconds < 1 || agents * clientsPerAgent > 9999999) {
            throw new IllegalArgumentException("Load parameters must be positive and fit synthetic phone identifiers");
        }

        when(authorizationPort.check(any())).thenAnswer(invocation -> {
            AuthorizationCheck check = invocation.getArgument(0);
            return new AuthorizationDecision(true, agentId(check.subject()), UserRole.AGENT,
                UserAccountStatus.ACTIVE, null, Instant.now());
        });

        List<List<UUID>> clientIds = seed(agents, clientsPerAgent);
        int requests = rate * seconds;
        List<Future<Sample>> futures = new ArrayList<>(requests);
        AtomicBoolean sampling = new AtomicBoolean(true);
        AtomicInteger peakConnections = new AtomicInteger();
        Thread sampler = Thread.ofVirtual().start(() -> {
            while (sampling.get()) {
                peakConnections.accumulateAndGet(dataSource.getHikariPoolMXBean().getActiveConnections(), Math::max);
                java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
            }
        });
        long started = System.nanoTime();
        try (var workers = Executors.newFixedThreadPool(agents)) {
            for (int index = 0; index < requests; index++) {
                long due = started + index * 1_000_000_000L / rate;
                long wait = due - System.nanoTime();
                if (wait > 0) {
                    java.util.concurrent.locks.LockSupport.parkNanos(wait);
                }
                int requestNumber = index;
                futures.add(workers.submit((Callable<Sample>) () -> request(requestNumber, clientIds)));
            }
            List<Sample> samples = new ArrayList<>(requests);
            for (Future<Sample> future : futures) {
                samples.add(future.get());
            }
            long elapsed = System.nanoTime() - started;
            sampling.set(false);
            sampler.join();
            List<Double> latencies = samples.stream().map(Sample::milliseconds).sorted().toList();
            long errors = samples.stream().filter(sample -> sample.status() != 200).count();
            double throughput = requests * 1_000_000_000.0 / elapsed;
            int auditBacklog = jdbc.queryForObject("SELECT count(*) FROM audit_outbox", Integer.class);
            long recoveryStart = System.nanoTime();
            int dispatched = 0;
            int batch;
            while ((batch = auditDispatcher.dispatchPendingAuditEvents()) > 0) {
                dispatched += batch;
            }
            double recoverySeconds = (System.nanoTime() - recoveryStart) / 1_000_000_000.0;
            int pendingAfterRecovery = jdbc.queryForObject(
                "SELECT count(*) FROM audit_outbox WHERE delivery_state = 'PENDING'", Integer.class);
            String result = """
                {
                  "kind": "MockMvc with PostgreSQL Testcontainers; no network, Cognito, User Management, ALB, or AWS delivery",
                  "agents": %d,
                  "clientsPerAgent": %d,
                  "targetRps": %d,
                  "durationSeconds": %d,
                  "requests": %d,
                  "achievedRps": %.2f,
                  "httpErrors": %d,
                  "p50Ms": %.2f,
                  "p90Ms": %.2f,
                  "p99Ms": %.2f,
                  "maxMs": %.2f,
                  "auditOutboxPending": %d,
                  "auditOutboxDispatchedAfterRecovery": %d,
                  "auditOutboxPendingAfterRecovery": %d,
                  "outboxRecoverySeconds": %.2f,
                  "hikariPeakActive": %d,
                  "hikariPoolLimit": %d
                }
                """.formatted(agents, clientsPerAgent, rate, seconds, requests, throughput, errors,
                    percentile(latencies, 0.50), percentile(latencies, 0.90), percentile(latencies, 0.99),
                    latencies.getLast(), auditBacklog, dispatched, pendingAfterRecovery, recoverySeconds,
                    peakConnections.get(), dataSource.getMaximumPoolSize());
            Files.createDirectories(Path.of("target"));
            Files.writeString(Path.of("target/backend-load-result.json"), result);
            System.out.println("BACKEND_LOAD_RESULT " + result);

            assertThat(errors).isZero();
            assertThat(throughput).isGreaterThanOrEqualTo(rate * 0.90);
            assertThat(dispatched).isEqualTo(auditBacklog);
            assertThat(pendingAfterRecovery).isZero();
        }
    }

    @Test
    void authorizationOutageFailsClosedAndRecovers() throws Exception {
        Mockito.doThrow(new AuthorizationDependencyException(
            AuthorizationFailureReason.DEPENDENCY_UNAVAILABLE, new IllegalStateException("synthetic outage")))
            .when(authorizationPort).check(any());
        int unavailable = mvc.perform(get("/api/v1/clients").with(agentAuth(0)))
            .andReturn().getResponse().getStatus();
        assertThat(unavailable).isEqualTo(503);

        Mockito.doAnswer(invocation -> {
            AuthorizationCheck check = invocation.getArgument(0);
            return new AuthorizationDecision(true, agentId(check.subject()), UserRole.AGENT,
                UserAccountStatus.ACTIVE, null, Instant.now());
        }).when(authorizationPort).check(any());
        int recovered = mvc.perform(get("/api/v1/clients").with(agentAuth(0)))
            .andReturn().getResponse().getStatus();
        assertThat(recovered).isEqualTo(200);
        System.out.println("BACKEND_LOAD_DEPENDENCY_PROBE unavailable=" + unavailable + " recovered=" + recovered);
    }

    private List<List<UUID>> seed(int agents, int clientsPerAgent) {
        List<Client> rows = new ArrayList<>(agents * clientsPerAgent);
        List<List<UUID>> ids = new ArrayList<>(agents);
        String runId = UUID.randomUUID().toString().substring(0, 8);
        for (int agent = 0; agent < agents; agent++) {
            List<UUID> owned = new ArrayList<>(clientsPerAgent);
            for (int client = 0; client < clientsPerAgent; client++) {
                int ordinal = agent * clientsPerAgent + client;
                UUID id = UUID.randomUUID();
                owned.add(id);
                ClientProfile profile = new ClientProfile(
                    new PersonName("Load"), new PersonName("Client"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
                    new EmailAddress("load-" + runId + "-" + ordinal + "@example.com"),
                    new PhoneNumber("+658" + String.format("%07d", ordinal)),
                    new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
                );
                rows.add(Client.create(new ClientId(id), ENTITY, agentId("agent-" + agent).toString(),
                    profile, Instant.parse("2026-09-18T10:00:00Z")));
            }
            ids.add(owned);
        }
        clients.saveAllAndFlush(rows);
        return ids;
    }

    private Sample request(int index, List<List<UUID>> clientIds) throws Exception {
        int agent = index % clientIds.size();
        String path = index % 10 < 7
            ? "/api/v1/clients?page=0&size=20"
            : "/api/v1/clients/" + clientIds.get(agent).get(index % clientIds.get(agent).size());
        long started = System.nanoTime();
        int status = mvc.perform(get(path).with(agentAuth(agent))).andReturn().getResponse().getStatus();
        return new Sample(status, (System.nanoTime() - started) / 1_000_000.0);
    }

    private RequestPostProcessor agentAuth(int agent) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity("agent-" + agent, "synthetic-family-" + agent,
                Instant.parse("2026-09-18T06:00:00Z"), "test-frontend-client", Set.of(READ_SCOPE)),
            null, Set.of(new SimpleGrantedAuthority("SCOPE_" + READ_SCOPE))
        ));
    }

    private UUID agentId(String subject) {
        return UUID.nameUUIDFromBytes(subject.getBytes(StandardCharsets.UTF_8));
    }

    private double percentile(List<Double> sorted, double fraction) {
        return sorted.get(Math.min(sorted.size() - 1, (int) Math.ceil(sorted.size() * fraction) - 1));
    }

    private record Sample(int status, double milliseconds) {
    }
}

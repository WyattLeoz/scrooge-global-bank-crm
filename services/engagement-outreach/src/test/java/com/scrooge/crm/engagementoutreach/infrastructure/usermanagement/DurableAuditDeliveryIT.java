package com.scrooge.crm.engagementoutreach.infrastructure.usermanagement;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.engagementoutreach.domain.event.DeliveryResult;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEvent;
import com.scrooge.crm.engagementoutreach.infrastructure.config.IntegrationProperties;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.StubServer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Real PostgreSQL persistence and HTTP response loss, with new store/subscriber instances after retry. */
@Testcontainers(disabledWithoutDocker = true)
class DurableAuditDeliveryIT {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);
    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @BeforeAll
    static void migrate() {
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
    }

    private JdbcAuditEnvelopeStore store() {
        return new JdbcAuditEnvelopeStore(jdbc, new DataSourceTransactionManager(dataSource));
    }

    private DomainEvent event() {
        var event = new DomainEvent(UUID.randomUUID(), "ATTEMPT_LOGGED", 1, UUID.randomUUID(), "agent", "corr-test",
                Instant.parse("2026-10-20T00:00:00Z"), JSON.readTree("{\"outcome\":\"CONNECTED\"}"));
        jdbc.update("INSERT INTO domain_event(event_id,event_type,event_version,client_id,actor_id,correlation_id,occurred_at,payload) "
                + "VALUES (?, ?, 1, ?, ?, ?, ?, CAST(? AS jsonb))", event.getEventId(), event.getEventType(),
                event.getClientId(), event.getActorId(), event.getCorrelationId(),
                java.sql.Timestamp.from(event.getOccurredAt()), event.getPayload().toString());
        return event;
    }

    @Test
    void lostResponseAndRestartWithRotatedKeyReuseCompleteCommittedEnvelope() throws Exception {
        try (var server = new StubServer()) {
            var event = event();
            String path = "/internal/v1/audit-events";
            var original = IntegrationFixtures.propertiesFor(server);
            var subscriber = new SharedAuditSubscriber(new IntegrationClients(original), store());
            // The server records the request before delaying its response past the read timeout.
            server.answer(path, 201, "{}", Duration.ofMillis(2500));
            assertThat(subscriber.deliver(event)).isEqualTo(DeliveryResult.RETRY);
            String committed = jdbc.queryForObject("SELECT request_body FROM shared_audit_envelope WHERE event_id = ?",
                    String.class, event.getEventId());
            assertThat(committed).isEqualTo(server.bodies(path).getFirst()).doesNotContain("CONNECTED");

            byte[] newKey = new byte[32];
            java.util.Arrays.fill(newKey, (byte) 7);
            var rotated = new IntegrationProperties(original.userManagementBaseUrl(), original.clientManagementBaseUrl(),
                    original.tokenUri(), original.clientId(), original.clientSecret(), "different-config-entity",
                    "rotated-key", java.util.Base64.getEncoder().encodeToString(newKey), original.authorizationScope(),
                    original.auditScope(), original.clientAccessScope());
            server.answer(path, 200, "{}");
            var restarted = new SharedAuditSubscriber(new IntegrationClients(rotated), store());
            assertThat(restarted.deliver(event)).isEqualTo(DeliveryResult.DELIVERED);
            assertThat(server.bodies(path)).containsExactly(committed, committed);
            assertThat(JSON.readTree(committed).path("encryptedPayload").path("keyId").asString()).isEqualTo("test-key-1");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM shared_audit_envelope WHERE event_id = ?",
                    Integer.class, event.getEventId())).isEqualTo(1);
        }
    }

    @Test
    void competingDispatchersChooseOneEnvelopeAndRestartDoesNotRecreateIt() throws Exception {
        var event = event();
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            Callable<String> create = () -> { start.await(); return store().getOrCreate(event.getEventId(), () -> UUID.randomUUID().toString()); };
            var a = workers.submit(create);
            var b = workers.submit(create);
            start.countDown();
            assertThat(a.get()).isEqualTo(b.get());
            assertThat(store().getOrCreate(event.getEventId(), () -> { throw new AssertionError("must not re-encrypt"); }))
                    .isEqualTo(a.get());
        }
    }

    @Test
    void failureToPersistNeverSendsAnAuditRequest() throws Exception {
        try (var server = new StubServer()) {
            var subscriber = new SharedAuditSubscriber(new IntegrationClients(IntegrationFixtures.propertiesFor(server)),
                    (id, create) -> { throw new IllegalStateException("database unavailable"); });
            assertThatThrownBy(() -> subscriber.deliver(event())).isInstanceOf(IllegalStateException.class);
            assertThat(server.hits("/internal/v1/audit-events")).isZero();
        }
    }
}

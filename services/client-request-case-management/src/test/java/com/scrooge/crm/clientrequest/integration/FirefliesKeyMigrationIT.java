package com.scrooge.crm.clientrequest.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** V22 deletes the Fireflies keys a V21 schema still holds; Calendar connections stay, as the previous release writes them. */
@Testcontainers(disabledWithoutDocker = true)
class FirefliesKeyMigrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Test
    void v22DeletesEveryFirefliesKeyAndKeepsCalendarConnections() {
        DataSource source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        FluentConfiguration configuration = flyway(source);
        configuration.target("21").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(source);
        connection(jdbc, "agent-1", "FIREFLIES", false);
        connection(jdbc, "agent-2", "FIREFLIES", true);
        UUID calendar = connection(jdbc, "agent-1", "GOOGLE_CALENDAR", false);

        assertThat(configuration.target("22").load().migrate().migrationsExecuted).isEqualTo(1);

        assertThat(jdbc.queryForList("SELECT id FROM client_request.meeting_source_connection", UUID.class))
            .containsExactly(calendar);
        assertThatThrownBy(() -> connection(jdbc, "agent-3", "FIREFLIES", false))
            .isInstanceOf(DataIntegrityViolationException.class);
        connection(jdbc, "agent-3", "GOOGLE_CALENDAR", false);
        assertThat(configuration.load().validateWithResult().validationSuccessful).isTrue();
    }

    // A session lock, as the service and the migration image use: V19 builds indexes concurrently.
    private static FluentConfiguration flyway(DataSource source) {
        return Flyway.configure().dataSource(source).defaultSchema("client_request")
            .schemas("client_request").locations("classpath:db/migration/client-request")
            .configuration(Map.of("flyway.postgresql.transactional.lock", "false"));
    }

    // Every column the previous release's entity writes. Only Fireflies filled in the account name.
    private static UUID connection(JdbcTemplate jdbc, String agent, String provider, boolean disconnected) {
        UUID id = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();
        jdbc.update("""
            INSERT INTO client_request.meeting_source_connection (id, agent_id, provider, credential_enc, key_id, account_email,
                account_name, connected_at, disconnected_at, status, last_used_at)
            VALUES (?, ?, ?, 'sealed', 'k1', 'agent@example.com', ?, ?, ?, 'CONNECTED', null)
            """, id, agent, provider, "FIREFLIES".equals(provider) ? "Agent One" : null, now, disconnected ? now : null);
        return id;
    }
}

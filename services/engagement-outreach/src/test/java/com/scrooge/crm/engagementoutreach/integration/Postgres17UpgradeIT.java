package com.scrooge.crm.engagementoutreach.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.Postgres17;
import java.math.BigDecimal;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** V2 data survives the additive audit, snapshot and development-receipt migrations. */
@Testcontainers
class Postgres17UpgradeIT {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    @Test void upgradeAndRepeatValidationPreserveFactsAndAudit() throws Exception {
        Postgres17.requireVersion(POSTGRES,"outreach-v2-to-v5");
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
        var configuration = Flyway.configure().dataSource(source).locations("classpath:db/migration");
        configuration.target("2").load().migrate();
        var jdbc = new JdbcTemplate(source);
        UUID client = UUID.randomUUID(), event = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO client_profile_snapshot VALUES (?, 'pg17-fixture', 'agent', 'Synthetic legacy client',
                '1980-01-01', '2020-01-01', 'ACTIVE', 'APPROVED', ARRAY['Savings'], 1, 10000.1234, 'SYNC', now())
            """,client);
        jdbc.update("""
            INSERT INTO domain_event(event_id,event_type,client_id,actor_id,correlation_id,occurred_at,payload)
            VALUES (?, 'ATTEMPT_LOGGED', ?, 'agent', 'pg17-upgrade', now(), '{"synthetic":true}')
            """,event,client);
        var latest = configuration.target("latest").load();
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM development_seed_receipt", Integer.class)).isZero();
        latest.validate();
        assertThat(jdbc.queryForObject("SELECT total_initial_deposit FROM client_profile_snapshot WHERE client_id=?",BigDecimal.class,client))
            .isEqualByComparingTo("10000.1234");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM domain_event WHERE event_id=?",Integer.class,event)).isEqualTo(1);
        String envelope = "{\"fixture\":\"opaque persisted encrypted wire request\"}";
        jdbc.update("INSERT INTO shared_audit_envelope(event_id,request_body) VALUES (?,?)",event,envelope);
        // V4 must permit source account names wider than V1's 20 characters and unrestricted exact numeric.
        jdbc.update("UPDATE client_profile_snapshot SET account_types=ARRAY[?],total_initial_deposit=? WHERE client_id=?",
            "Synthetic account type over 20 chars",new BigDecimal("12345678901234567890.12345678"),client);
        assertThat(latest.migrate().migrationsExecuted).isZero();
        latest.validate();
        assertThat(jdbc.queryForObject("SELECT total_initial_deposit FROM client_profile_snapshot WHERE client_id=?",BigDecimal.class,client))
            .isEqualByComparingTo("12345678901234567890.12345678");
        assertThat(jdbc.queryForObject("SELECT request_body FROM shared_audit_envelope WHERE event_id=?",String.class,event)).isEqualTo(envelope);
    }
}

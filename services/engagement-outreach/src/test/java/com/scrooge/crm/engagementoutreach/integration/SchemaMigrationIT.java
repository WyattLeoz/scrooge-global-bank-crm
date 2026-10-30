package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Flyway builds the schema from an empty database, and Hibernate's {@code ddl-auto: validate}
 * accepts every entity against it. A mapping that disagrees with the DDL fails context startup.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class SchemaMigrationIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Environment environment;

    @Test
    void postgresRuntimeIsExactly177() throws Exception {
        Postgres17.requireVersion(POSTGRES, "outreach-schema");
    }

    @Test
    void hibernateValidatesInsteadOfGeneratingTheSchema() {
        // Guards against a test-side config file shadowing main/application.yml, which would
        // silently fall back to no validation at all.
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
    }

    @Test
    void everyMigrationIsAppliedSuccessfully() {
        List<String> applied = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class);

        assertThat(applied).containsExactly("1", "2", "3", "4", "5", "6", "7");
    }

    @Test
    void everyTableExists() {
        List<String> tables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name <> 'flyway_schema_history'
                """, String.class);

        assertThat(tables).containsExactlyInAnyOrder(
                "client_profile_snapshot", "engagement_state", "engagement_transition", "client_closure",
                "channel_suppression", "campaign", "campaign_membership", "contact_attempt",
                "scheduled_callback", "scheduled_job_run", "domain_event", "event_delivery", "attempt_log_response", "shared_audit_envelope", "snapshot_sync_run", "snapshot_sync_client",
                "snapshot_sync_page", "snapshot_publication", "snapshot_sync_anomaly", "development_seed_receipt", "outreach_workflow", "outreach_workflow_version", "outreach_workflow_run", "outreach_workflow_dispatch");
    }
}

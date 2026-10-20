package com.scrooge.crm.clientmanagement.integration;

import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.count;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.openSource;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.seedSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationConflictException;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrator;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Proves a target natural-key collision rolls back every write made by the migration transaction. */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class AccountMigrationUniqueCollisionIT {

    private static final String SECOND_EVENT_ID = "88888888-8888-8888-8888-888888888888";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> TARGET = new PostgreSQLContainer<>("postgres:18.6-alpine");

    @Container
    static final PostgreSQLContainer<?> SOURCE = new PostgreSQLContainer<>("postgres:18.6-alpine");

    static String readonlyUrl;

    @Autowired
    AccountMigrator migrator;

    @Autowired
    JdbcTemplate targetJdbc;

    @BeforeAll
    static void seed() throws Exception {
        readonlyUrl = seedSource(SOURCE);
        try (Connection admin = DriverManager.getConnection(
                SOURCE.getJdbcUrl(), SOURCE.getUsername(), SOURCE.getPassword());
             Statement statement = admin.createStatement()) {
            statement.execute("TRUNCATE bank_account, audit_outbox, reservation_commit_outbox");
            statement.execute("""
                CREATE TABLE account_notification_outbox (
                    event_id UUID PRIMARY KEY,
                    operation_id VARCHAR(128) NOT NULL,
                    correlation_id VARCHAR(128) NOT NULL,
                    client_id UUID NOT NULL,
                    account_id UUID NOT NULL,
                    event_type VARCHAR(40) NOT NULL,
                    occurred_at TIMESTAMPTZ NOT NULL,
                    deduplication_key VARCHAR(200) NOT NULL,
                    delivery_state VARCHAR(16) NOT NULL,
                    attempt_count INTEGER NOT NULL,
                    created_at TIMESTAMPTZ NOT NULL,
                    available_at TIMESTAMPTZ NOT NULL,
                    last_attempt_at TIMESTAMPTZ,
                    delivered_at TIMESTAMPTZ
                )
                """);
            statement.execute("""
                INSERT INTO account_notification_outbox (
                    event_id, operation_id, correlation_id, client_id, account_id, event_type,
                    occurred_at, deduplication_key, delivery_state, attempt_count, created_at, available_at)
                VALUES
                    ('77777777-7777-7777-7777-777777777777', 'op-1', 'corr-1',
                     '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
                     'ACCOUNT_CREATED', '2026-10-01T00:00:00Z', 'shared-source-key', 'PENDING', 0,
                     '2026-10-01T00:00:00Z', '2026-10-01T00:00:00Z'),
                    ('88888888-8888-8888-8888-888888888888', 'op-2', 'corr-2',
                     '11111111-1111-1111-1111-111111111111', '33333333-3333-3333-3333-333333333333',
                     'ACCOUNT_DELETED', '2026-10-02T00:00:00Z', 'shared-source-key', 'PENDING', 0,
                     '2026-10-02T00:00:00Z', '2026-10-02T00:00:00Z')
                """);
            statement.execute("GRANT SELECT ON account_notification_outbox TO crm_account_migration_reader");
        }
    }

    @Test
    void naturalKeyCollisionReportsTheRejectedRowAndRollsBackPriorWrites() {
        assertThatThrownBy(() -> migrator.migrate(openSource(readonlyUrl)))
            .isInstanceOf(AccountMigrationConflictException.class)
            .satisfies(exception -> assertThat(((AccountMigrationConflictException) exception).identifier())
                .isEqualTo(SECOND_EVENT_ID));

        assertThat(count(targetJdbc, "SELECT count(*) FROM account_notification_outbox")).isZero();
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_migration_outbox_ledger")).isZero();
    }
}

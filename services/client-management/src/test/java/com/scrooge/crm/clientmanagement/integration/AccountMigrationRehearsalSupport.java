package com.scrooge.crm.clientmanagement.integration;

import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationSource;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.infrastructure.config.AccountMigrationProperties;
import com.scrooge.crm.clientmanagement.infrastructure.consolidation.AccountMigrationSourceFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Shared helpers for the Task 6.1 rehearsal integration tests. Each rehearsal scenario gets its own
 * source and target container so scenarios cannot interfere with each other (the target
 * {@code bank_account} table forbids hard deletion, so cross-test cleanup is not possible).
 */
final class AccountMigrationRehearsalSupport {

    static final String ENTITY = "SG-TEST-ENTITY";
    static final UUID CLIENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID ACTIVE_ACCOUNT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    static final UUID DELETED_ACCOUNT = UUID.fromString("33333333-3333-3333-3333-333333333333");
    static final UUID AUDIT_PENDING = UUID.fromString("44444444-4444-4444-4444-444444444444");
    static final UUID AUDIT_DELIVERED = UUID.fromString("55555555-5555-5555-5555-555555555555");
    static final UUID RESERVATION_COMMAND = UUID.fromString("66666666-6666-6666-6666-666666666666");

    /** Same canonical digest expression on source and target: per-row sha256, newline-joined, sha256. */
    static final String ACCOUNT_AGGREGATE_DIGEST = """
        SELECT encode(sha256(string_agg(per_row, E'\\n' ORDER BY account_id)::bytea), 'hex')
        FROM (
            SELECT account_id, encode(sha256(jsonb_build_array(
                account_id::text, client_id::text, account_type, account_status,
                to_char(opening_date, 'YYYY-MM-DD'), initial_deposit::text, currency, branch_id,
                to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                to_char(deleted_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                record_version::text)::text::bytea), 'hex') AS per_row
            FROM bank_account
        ) rows
        """;

    static final String AUDIT_SOURCE_AGGREGATE_DIGEST = auditAggregateDigest("audit_outbox",
        "WHERE delivery_status <> 'DELIVERED'");
    static final String AUDIT_TARGET_AGGREGATE_DIGEST = auditAggregateDigest("account_audit_outbox", "");

    static final String RESERVATION_SOURCE_AGGREGATE_DIGEST = reservationAggregateDigest(
        "reservation_commit_outbox", "WHERE completed_at IS NULL");
    static final String RESERVATION_TARGET_AGGREGATE_DIGEST = reservationAggregateDigest(
        "account_reservation_commit_outbox", "");

    private AccountMigrationRehearsalSupport() {
    }

    private static String auditAggregateDigest(String table, String predicate) {
        return """
            SELECT encode(sha256(coalesce(string_agg(per_row, E'\\n' ORDER BY event_id), '')::bytea), 'hex')
            FROM (
                SELECT event_id, encode(sha256(jsonb_build_array(
                    event_id::text, operation_id, correlation_id, actor_id, client_id::text,
                    account_id::text, action, outcome,
                    to_char(occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                    to_char(delivered_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                    attempts::text, delivery_status,
                    to_char(next_attempt_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                    last_error_category,
                    to_char(failed_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                    redrive_count::text)::text::bytea), 'hex') AS per_row
                FROM %s %s
            ) rows
            """.formatted(table, predicate);
    }

    private static String reservationAggregateDigest(String table, String predicate) {
        return """
            SELECT encode(sha256(coalesce(string_agg(per_row, E'\\n' ORDER BY command_id), '')::bytea), 'hex')
            FROM (
                SELECT command_id, encode(sha256(jsonb_build_array(
                    command_id::text, reservation_id::text, correlation_id,
                    to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                    to_char(completed_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                    attempts::text)::text::bytea), 'hex') AS per_row
                FROM %s %s
            ) rows
            """.formatted(table, predicate);
    }

    /** Seeds the source container with the fixture schema and a dedicated read-only login. */
    static String seedSource(PostgreSQLContainer<?> source) throws Exception {
        try (Connection admin = DriverManager.getConnection(source.getJdbcUrl(), source.getUsername(), source.getPassword());
             Statement statement = admin.createStatement()) {
            statement.execute(readFixture());
            statement.execute("CREATE ROLE crm_account_migration_reader LOGIN PASSWORD 'readonly'");
            statement.execute("GRANT USAGE ON SCHEMA public TO crm_account_migration_reader");
            statement.execute("GRANT SELECT ON ALL TABLES IN SCHEMA public TO crm_account_migration_reader");
        }
        return source.getJdbcUrl();
    }

    static AccountMigrationSource openSource(String readonlyUrl) {
        var properties = new AccountMigrationProperties(
            "ACCOUNT-MANAGEMENT", readonlyUrl, "crm_account_migration_reader", "readonly", ENTITY);
        return new AccountMigrationSourceFactory(properties).open();
    }

    static JdbcTemplate admin(PostgreSQLContainer<?> container) {
        return new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
            container.getJdbcUrl(), container.getUsername(), container.getPassword()));
    }

    static void ensureClient(ClientRepository clients) {
        if (clients.findById(CLIENT_ID).isPresent()) {
            return;
        }
        ClientProfile profile = new ClientProfile(
            new PersonName("Migration"), new PersonName("Client"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("migration.client@example.com"),
            new PhoneNumber("+6591234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        clients.saveAndFlush(Client.create(
            new ClientId(CLIENT_ID), ENTITY, UUID.randomUUID().toString(), profile,
            Instant.parse("2026-09-01T00:00:00Z")));
    }

    static long count(JdbcTemplate jdbc, String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    static String readFixture() throws IOException {
        try (var input = new ClassPathResource("consolidation/account-management-source.sql").getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Wraps a real source but exposes only the given accounts and no outbox rows, to simulate a run
     * interrupted after committing only some source rows.
     */
    static AccountMigrationSource partialSnapshot(AccountMigrationSource delegate, List<UUID> accountIds) {
        return new AccountMigrationSource() {
            @Override
            public String sourceSystem() {
                return delegate.sourceSystem();
            }

            @Override
            public String legalEntityId() {
                return delegate.legalEntityId();
            }

            @Override
            public List<com.scrooge.crm.clientmanagement.domain.migration.AccountSourceRow> accounts() {
                return delegate.accounts().stream().filter(row -> accountIds.contains(row.accountId())).toList();
            }

            @Override
            public List<com.scrooge.crm.clientmanagement.domain.migration.AccountAuditSourceRow> auditOutbox() {
                return delegate.auditOutbox();
            }

            @Override
            public List<com.scrooge.crm.clientmanagement.domain.migration.AccountReservationSourceRow> reservationOutbox() {
                return delegate.reservationOutbox();
            }

            @Override
            public List<com.scrooge.crm.clientmanagement.domain.migration.AccountNotificationSourceRow> notificationOutbox() {
                return delegate.notificationOutbox();
            }

            @Override
            public void close() {
                delegate.close();
            }
        };
    }
}

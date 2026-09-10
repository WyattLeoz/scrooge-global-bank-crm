package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Verifies the schema against real PostgreSQL.
 *
 * <p>Deliberately not H2. Two of this schema's most important guarantees — the
 * single-root partial unique index and case-insensitive email reservation that
 * survives deletion — depend on PostgreSQL behaviour that an in-memory
 * substitute will not reproduce. Testing them anywhere else would prove nothing.
 *
 * <p>Runs Flyway directly rather than through a Spring context, so it tests the
 * migration itself without needing a reachable identity provider.
 */
@Testcontainers(disabledWithoutDocker = true)
class SchemaMigrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static DataSource dataSource;

    @BeforeAll
    static void migrate() {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(POSTGRES.getJdbcUrl());
        ds.setUser(POSTGRES.getUsername());
        ds.setPassword(POSTGRES.getPassword());
        dataSource = ds;

        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
    }

    @Test
    void migrationCreatesBothAuthoritativeTables() throws SQLException {
        assertThat(tableExists("crm_user")).isTrue();
        assertThat(tableExists("crm_session")).isTrue();
        assertThat(tableExists("crm_email_reservation")).isTrue();
    }

    @Test
    void aSecondRootAdminIsRejectedByTheDatabase() throws SQLException {
        insertUser("root-first@bank.com", "ROOT_ADMIN", "ACTIVE");

        // The single-root rule is a database invariant, not an application check,
        // so concurrent bootstrap attempts cannot both succeed.
        assertThatThrownBy(() -> insertUser("root-second@bank.com", "ROOT_ADMIN", "ACTIVE"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_crm_user_single_root");
    }

    @Test
    void manyAdminsAndAgentsAreAllowed() throws SQLException {
        insertUser("admin-a@bank.com", "ADMIN", "ACTIVE");
        insertUser("admin-b@bank.com", "ADMIN", "ACTIVE");
        insertUser("agent-a@bank.com", "AGENT", "ACTIVE");

        assertThat(countWhere("role = 'ADMIN'")).isGreaterThanOrEqualTo(2);
    }

    @Test
    void emailIsReservedCaseInsensitively() throws SQLException {
        insertUser("Alice@bank.com", "AGENT", "ACTIVE");

        assertThatThrownBy(() -> insertUser("alice@bank.com", "AGENT", "ACTIVE"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_crm_user_email_normalized");
    }

    @Test
    void aDeletedAccountKeepsItsEmailReserved() throws SQLException {
        insertUser("gone@bank.com", "AGENT", "DELETED");

        // Deletion is soft and the reservation is not filtered on status, so the
        // address can never be handed to a new user.
        assertThatThrownBy(() -> insertUser("gone@bank.com", "AGENT", "ACTIVE"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_crm_user_email_normalized");
    }

    @Test
    void deletedStatusWithoutATimestampIsRejected() {
        assertThatThrownBy(() -> insertUserRaw(UUID.randomUUID(), "bad@bank.com", "AGENT", "DELETED", null))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_crm_user_deleted_consistent");
    }

    @Test
    void anUnknownRoleIsRejected() {
        assertThatThrownBy(() -> insertUser("super@bank.com", "SUPER_ADMIN", "ACTIVE"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_crm_user_role");
    }

    private static boolean tableExists(String name) throws SQLException {
        try (Connection c = dataSource.getConnection();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(
                        "select to_regclass('public." + name + "') is not null as present")) {
            return rs.next() && rs.getBoolean("present");
        }
    }

    private static int countWhere(String predicate) throws SQLException {
        try (Connection c = dataSource.getConnection();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("select count(*) from crm_user where " + predicate)) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private static void insertUser(String email, String role, String status) throws SQLException {
        String deletedAt = "DELETED".equals(status) ? "now()" : null;
        insertUserRaw(UUID.randomUUID(), email, role, status, deletedAt);
    }

    private static void insertUserRaw(UUID id, String email, String role, String status, String deletedAtExpr)
            throws SQLException {
        String sql = """
                insert into crm_user
                  (id, first_name, last_name, email, email_normalized, role, status, deleted_at)
                values ('%s', 'Test', 'User', '%s', lower('%s'), '%s', '%s', %s)
                """
                .formatted(id, email, email, role, status, deletedAtExpr == null ? "null" : deletedAtExpr);
        try (Connection c = dataSource.getConnection();
                Statement s = c.createStatement()) {
            s.executeUpdate(sql);
        }
    }
}

package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers(disabledWithoutDocker = true)
class LegacyPromotionMigrationRecoveryIT {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @TempDir
    Path legacyMigrations;

    @Test
    void reconcilesAppliedBranchMigrationsWithoutLosingDataOrSkippingMainSql() throws Exception {
        Path migrations = Path.of("src/main/resources/db/migration/user-management");
        try (var files = Files.list(migrations)) {
            for (Path migration : files.toList()) {
                String name = migration.getFileName().toString();
                // The pre-main branch history ended at its V12 (main's V13); later migrations were
                // never part of it.
                if (name.equals("V11__allow_multiple_root_admins.sql") || version(name) > 13) {
                    continue;
                }
                name = name.replace("V12__add_promotion", "V11__add_promotion")
                        .replace("V13__reserve_promotion", "V12__reserve_promotion");
                Files.copy(migration, legacyMigrations.resolve(name));
            }
        }
        configured("filesystem:" + legacyMigrations).migrate();
        Flyway current = configured("classpath:db/migration/user-management");
        assertThatThrownBy(current::validate).isInstanceOf(FlywayValidateException.class)
                .hasMessageContaining("checksum mismatch");

        try (var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                var statement = connection.createStatement()) {
            statement.execute("SET search_path TO user_management");
            statement.execute("""
                    INSERT INTO crm_user (id, first_name, last_name, email, email_normalized, role, status)
                    VALUES ('00000000-0000-0000-0000-000000000001', 'Existing', 'Root',
                            'existing@bank.test', 'existing@bank.test', 'ROOT_ADMIN', 'ACTIVE')
                    """);
            statement.execute(Files.readString(Path.of("db/reconcile-local-promotion-history.sql")));
            try (var rows = statement.executeQuery("SELECT count(*) FROM crm_user")) {
                rows.next();
                assertThat(rows.getInt(1)).isEqualTo(1);
            }
            // The main V11 SQL really ran: another root is now permitted.
            statement.execute("""
                    INSERT INTO crm_user (id, first_name, last_name, email, email_normalized, role, status)
                    VALUES ('00000000-0000-0000-0000-000000000002', 'New', 'Root',
                            'new@bank.test', 'new@bank.test', 'ROOT_ADMIN', 'ACTIVE')
                    """);
            current.validate();
            assertThat(current.migrate().migrationsExecuted).isZero();
            // Refuse to run against an already-reconciled or otherwise unexpected database.
            assertThatThrownBy(() -> statement.execute(Files.readString(Path.of("db/reconcile-local-promotion-history.sql"))))
                    .hasMessageContaining("Recovery refused");
            statement.execute("ROLLBACK");
        }
    }

    private Flyway configured(String location) {
        return Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations(location).defaultSchema("user_management").schemas("user_management")
                // The recovery concerns history up to main's V13 (the legacy copy ends at its V12);
                // later migrations are upgrades that SchemaMigrationIT covers.
                .target(location.startsWith("classpath:") ? "13" : "latest").load();
    }

    private static int version(String migration) {
        return Integer.parseInt(migration.substring(1, migration.indexOf("__")));
    }
}

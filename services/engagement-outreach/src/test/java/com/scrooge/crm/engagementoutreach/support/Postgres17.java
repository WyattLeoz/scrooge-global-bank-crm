package com.scrooge.crm.engagementoutreach.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Exact local compatibility target; no floating-major or alternate-version fallback. */
public final class Postgres17 {
    // Digest resolved from postgres:17.7-alpine; digest-only syntax is supported by Boot/Testcontainers.
    public static final DockerImageName IMAGE = DockerImageName.parse(
        "postgres@sha256:bb377b7239d2774ac8cc76f481596ce96c5a6b5e9d141f6d0a0ee371a6e7c0f2");
    private Postgres17() { }

    public static void requireVersion(PostgreSQLContainer database, String component) throws Exception {
        try (var connection = DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(), database.getPassword());
                var statement = connection.createStatement();
                var result = statement.executeQuery("SELECT current_setting('server_version'), current_setting('server_version_num')")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString(2)).as(component + " PostgreSQL runtime version").isEqualTo("170007");
            System.out.printf("PG_COMPAT component=%s server_version=%s server_version_num=%s%n", component, result.getString(1), result.getString(2));
        }
    }
}

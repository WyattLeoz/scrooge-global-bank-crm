package com.scrooge.crm.clientmanagement.integration;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * A new, empty database inside the shared PostgreSQL, for tests that need one of their own (the
 * legacy Account database a migration reads, or a target a command migrates by itself). Creating
 * one takes milliseconds, where a container of its own took seconds.
 */
record ScratchDatabase(String url, String username, String password) {

    static ScratchDatabase create(String purpose) throws SQLException {
        PostgreSQLContainer postgres = SharedDatabase.Container.postgres();
        String name = purpose + "_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection admin = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             var statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
        }
        String url = "jdbc:postgresql://" + postgres.getHost() + ":"
            + postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/" + name;
        return new ScratchDatabase(url, postgres.getUsername(), postgres.getPassword());
    }

    Connection connect() throws SQLException {
        return DriverManager.getConnection(url, username, password);
    }

    JdbcTemplate jdbc() {
        return new JdbcTemplate(new DriverManagerDataSource(url, username, password));
    }
}

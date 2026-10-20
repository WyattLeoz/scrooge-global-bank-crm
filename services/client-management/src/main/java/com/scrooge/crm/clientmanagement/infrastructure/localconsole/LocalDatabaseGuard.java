package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Refuses destructive local operations unless the connected database is exactly the dedicated
 * validation database. A browser-facing proxy or a runtime flag is never sufficient: the check runs
 * against the real connection.
 */
@Component
@Profile("local-console")
public class LocalDatabaseGuard {

    private final JdbcTemplate jdbc;
    private final LocalConsoleProperties properties;

    public LocalDatabaseGuard(JdbcTemplate jdbc, LocalConsoleProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    public void requireDedicatedValidationDatabase() {
        if (!properties.active()) {
            throw new LocalDatabaseOperationRefusedException("crm.local-console.enabled must be true");
        }
        String current = jdbc.queryForObject("SELECT current_database()", String.class);
        if (current == null || !current.equals(properties.database())) {
            throw new LocalDatabaseOperationRefusedException(
                "Refusing destructive operation: connected database '" + current
                    + "' is not the dedicated validation database '" + properties.database() + "'");
        }
    }
}

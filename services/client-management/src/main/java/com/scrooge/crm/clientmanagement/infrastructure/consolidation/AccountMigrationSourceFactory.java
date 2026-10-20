package com.scrooge.crm.clientmanagement.infrastructure.consolidation;

import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationSource;
import com.scrooge.crm.clientmanagement.infrastructure.config.AccountMigrationProperties;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.springframework.stereotype.Component;

/**
 * Opens the read-only Account Management source snapshot.
 *
 * <p>
 * The connection is created with a dedicated read-only credential and never with the Client
 * Management writer, forced read-only, and pinned to {@code REPEATABLE READ READ ONLY} so every list
 * in the run observes one consistent snapshot. The transaction is opened explicitly here so the
 * snapshot boundary is established before the first query.
 */
@Component
public class AccountMigrationSourceFactory {

    private final AccountMigrationProperties properties;

    public AccountMigrationSourceFactory(AccountMigrationProperties properties) {
        this.properties = properties;
    }

    public AccountMigrationSource open() {
        require(properties.sourceUrl(), "CRM_ACCOUNT_MIGRATION_SOURCE_URL");
        require(properties.sourceUsername(), "CRM_ACCOUNT_MIGRATION_SOURCE_USERNAME");
        require(properties.legalEntityId(), "CRM_LEGAL_ENTITY_ID");
        try {
            Connection connection = DriverManager.getConnection(
                properties.sourceUrl(), properties.sourceUsername(), properties.sourcePassword());
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY");
                statement.execute("SET TIME ZONE 'UTC'");
            }
            return new JdbcAccountMigrationSource(
                connection, properties.sourceSystem(), properties.legalEntityId(), notificationTablePresent(connection));
        } catch (SQLException failure) {
            throw new IllegalStateException("cannot open the read-only account migration source", failure);
        }
    }

    private static void require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is required to run the account migration");
        }
    }

    private static boolean notificationTablePresent(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT 1 FROM information_schema.tables WHERE table_name = 'account_notification_outbox'")) {
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        }
    }
}

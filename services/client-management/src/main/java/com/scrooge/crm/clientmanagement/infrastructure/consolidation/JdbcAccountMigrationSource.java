package com.scrooge.crm.clientmanagement.infrastructure.consolidation;

import com.scrooge.crm.clientmanagement.domain.migration.AccountAuditSourceRow;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationSource;
import com.scrooge.crm.clientmanagement.domain.migration.AccountNotificationSourceRow;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationDeliveryState;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationEventType;
import com.scrooge.crm.clientmanagement.domain.migration.AccountReservationSourceRow;
import com.scrooge.crm.clientmanagement.domain.migration.AccountSourceRow;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Read-only JDBC view of the retired Account Management database, materialized inside a single
 * repeatable-read, read-only transaction so every list is drawn from one consistent snapshot.
 *
 * <p>
 * The connection is held for the lifetime of the run and released by {@link #close()}. It is created
 * only by the one-shot cutover command, so no long-lived cross-database runtime dependency exists.
 */
public final class JdbcAccountMigrationSource implements AccountMigrationSource {

    private static final String ACCOUNTS = """
        SELECT account_id, client_id, account_type, account_status, opening_date, initial_deposit,
               currency, branch_id, created_at, deleted_at, record_version
        FROM bank_account
        ORDER BY account_id
        """;

    private static final String AUDIT_OUTBOX = """
        SELECT event_id, operation_id, correlation_id, actor_id, client_id, account_id, action, outcome,
               occurred_at, delivered_at, attempts, delivery_status, next_attempt_at,
               last_error_category, failed_at, redrive_count
        FROM audit_outbox
        WHERE delivery_status <> 'DELIVERED'
        ORDER BY event_id
        """;

    private static final String RESERVATION_OUTBOX = """
        SELECT command_id, reservation_id, correlation_id, created_at, completed_at, attempts
        FROM reservation_commit_outbox
        WHERE completed_at IS NULL
        ORDER BY command_id
        """;

    private static final String NOTIFICATION_OUTBOX = """
        SELECT event_id, operation_id, correlation_id, client_id, account_id, event_type, occurred_at,
               deduplication_key, delivery_state, attempt_count, created_at, available_at,
               last_attempt_at, delivered_at
        FROM account_notification_outbox
        WHERE delivery_state <> 'DELIVERED'
        ORDER BY event_id
        """;

    private final Connection connection;
    private final String sourceSystem;
    private final String legalEntityId;
    private final boolean notificationTablePresent;

    JdbcAccountMigrationSource(
        Connection connection, String sourceSystem, String legalEntityId, boolean notificationTablePresent
    ) {
        this.connection = connection;
        this.sourceSystem = sourceSystem;
        this.legalEntityId = legalEntityId;
        this.notificationTablePresent = notificationTablePresent;
    }

    @Override
    public String sourceSystem() {
        return sourceSystem;
    }

    @Override
    public String legalEntityId() {
        return legalEntityId;
    }

    @Override
    public List<AccountSourceRow> accounts() {
        return query(ACCOUNTS, resultSet -> new AccountSourceRow(
            sourceSystem,
            legalEntityId,
            uuid(resultSet, "account_id"),
            uuid(resultSet, "client_id"),
            resultSet.getString("account_type"),
            resultSet.getString("account_status"),
            localDate(resultSet, "opening_date"),
            resultSet.getBigDecimal("initial_deposit"),
            resultSet.getString("currency"),
            resultSet.getString("branch_id"),
            instant(resultSet, "created_at"),
            instant(resultSet, "deleted_at"),
            resultSet.getLong("record_version")));
    }

    @Override
    public List<AccountAuditSourceRow> auditOutbox() {
        return query(AUDIT_OUTBOX, resultSet -> new AccountAuditSourceRow(
            uuid(resultSet, "event_id"),
            resultSet.getString("operation_id"),
            resultSet.getString("correlation_id"),
            resultSet.getString("actor_id"),
            uuid(resultSet, "client_id"),
            uuid(resultSet, "account_id"),
            resultSet.getString("action"),
            resultSet.getString("outcome"),
            instant(resultSet, "occurred_at"),
            instant(resultSet, "delivered_at"),
            resultSet.getInt("attempts"),
            enumValue(AccountAuditDeliveryStatus.class, resultSet, "delivery_status", uuid(resultSet, "event_id")),
            instant(resultSet, "next_attempt_at"),
            resultSet.getString("last_error_category"),
            instant(resultSet, "failed_at"),
            resultSet.getInt("redrive_count")));
    }

    @Override
    public List<AccountReservationSourceRow> reservationOutbox() {
        return query(RESERVATION_OUTBOX, resultSet -> new AccountReservationSourceRow(
            uuid(resultSet, "command_id"),
            uuid(resultSet, "reservation_id"),
            resultSet.getString("correlation_id"),
            instant(resultSet, "created_at"),
            instant(resultSet, "completed_at"),
            resultSet.getInt("attempts")));
    }

    @Override
    public List<AccountNotificationSourceRow> notificationOutbox() {
        if (!notificationTablePresent) {
            return List.of();
        }
        return query(NOTIFICATION_OUTBOX, resultSet -> new AccountNotificationSourceRow(
            uuid(resultSet, "event_id"),
            resultSet.getString("operation_id"),
            resultSet.getString("correlation_id"),
            uuid(resultSet, "client_id"),
            uuid(resultSet, "account_id"),
            enumValue(AccountNotificationEventType.class, resultSet, "event_type", uuid(resultSet, "event_id")),
            instant(resultSet, "occurred_at"),
            resultSet.getString("deduplication_key"),
            enumValue(AccountNotificationDeliveryState.class, resultSet, "delivery_state", uuid(resultSet, "event_id")),
            resultSet.getInt("attempt_count"),
            instant(resultSet, "created_at"),
            instant(resultSet, "available_at"),
            instant(resultSet, "last_attempt_at"),
            instant(resultSet, "delivered_at")));
    }

    @Override
    public void close() {
        try {
            connection.close();
        } catch (SQLException ignored) {
            // The snapshot is being discarded; a failed close must not mask the run result.
        }
    }

    private <T> List<T> query(String sql, RowMapper<T> mapper) {
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            List<T> rows = new ArrayList<>();
            while (resultSet.next()) {
                rows.add(mapper.map(resultSet));
            }
            return rows;
        } catch (SQLException failure) {
            throw new IllegalStateException("read-only account migration snapshot query failed", failure);
        }
    }

    static UUID uuid(ResultSet resultSet, String column) throws SQLException {
        return resultSet.getObject(column, UUID.class);
    }

    static Instant instant(ResultSet resultSet, String column) throws SQLException {
        OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    static LocalDate localDate(ResultSet resultSet, String column) throws SQLException {
        return resultSet.getObject(column, LocalDate.class);
    }

    private static <E extends Enum<E>> E enumValue(
        Class<E> enumType, ResultSet resultSet, String column, UUID identifier
    ) throws SQLException {
        try {
            return Enum.valueOf(enumType, resultSet.getString(column));
        } catch (IllegalArgumentException invalid) {
            throw new com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationConflictException(
                identifier.toString(), "invalid source enum value for " + identifier + " column " + column);
        }
    }

    @FunctionalInterface
    private interface RowMapper<T> {

        T map(ResultSet resultSet) throws SQLException;
    }
}

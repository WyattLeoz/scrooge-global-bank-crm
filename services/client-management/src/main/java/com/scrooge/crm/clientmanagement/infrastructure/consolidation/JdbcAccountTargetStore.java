package com.scrooge.crm.clientmanagement.infrastructure.consolidation;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationConflictException;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationDeliveryState;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationEventType;
import com.scrooge.crm.clientmanagement.domain.account.AccountReservationCommitCommand;
import com.scrooge.crm.clientmanagement.domain.migration.AccountTargetStore;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

/**
 * Target-side writes for the account cutover, executed on the combined Client Management database
 * through {@link JdbcTemplate} inside the migrator's existing transaction.
 *
 * <p>
 * Writes are identifier-preserving inserts with {@code ON CONFLICT DO NOTHING}; every column that
 * carries a source identifier, timestamp, version, lifecycle, soft-deletion, or delivery state is
 * supplied explicitly so PostgreSQL triggers and defaults cannot rewrite it. A row that violates a
 * constraint (for example a missing client) is surfaced as a conflict carrying the identifier rather
 * than being silently dropped.
 */
@Component
public class JdbcAccountTargetStore implements AccountTargetStore {

    private final JdbcTemplate jdbc;

    public JdbcAccountTargetStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Account> findAccount(UUID accountId) {
        var rows = jdbc.query("""
            SELECT account_id, client_id, legal_entity_id, account_type, account_status, opening_date,
                   initial_deposit, currency, branch_id, created_at, deleted_at, record_version
            FROM bank_account WHERE account_id = ?
            """, ACCOUNT_MAPPER, accountId);
        return rows.stream().findFirst();
    }

    @Override
    public void insertAccount(Account account) {
        insert(account.accountId(), "account", """
                INSERT INTO bank_account (
                    account_id, client_id, legal_entity_id, account_type, account_status, opening_date,
                    initial_deposit, currency, branch_id, created_at, deleted_at, record_version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """,
            account.accountId(), account.clientId(), account.legalEntityId(), account.accountType(),
            account.accountStatus(), account.openingDate(), account.initialDeposit(), account.currency(),
            account.branchId(), timestamp(account.createdAt()), timestamp(account.deletedAt()),
            account.recordVersion());
    }

    @Override
    public Optional<AccountAuditOutbox> findAuditOutbox(UUID eventId) {
        return jdbc.query("""
            SELECT event_id, operation_id, correlation_id, actor_id, client_id, account_id, action, outcome,
                   occurred_at, delivered_at, attempts, delivery_status, next_attempt_at,
                   last_error_category, failed_at, redrive_count
            FROM account_audit_outbox WHERE event_id = ?
            """, AUDIT_MAPPER, eventId).stream().findFirst();
    }

    @Override
    public void insertAuditOutbox(AccountAuditOutbox outbox) {
        insert(outbox.eventId(), "audit outbox", """
                INSERT INTO account_audit_outbox (
                    event_id, operation_id, correlation_id, actor_id, client_id, account_id, action, outcome,
                    occurred_at, delivered_at, attempts, delivery_status, next_attempt_at,
                    last_error_category, failed_at, redrive_count)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """,
            outbox.eventId(), outbox.operationId(), outbox.correlationId(), outbox.actorId(),
            outbox.clientId(), outbox.accountId(), outbox.action(), outbox.outcome(),
            timestamp(outbox.occurredAt()), timestamp(outbox.deliveredAt()), outbox.attempts(),
            outbox.deliveryStatus().name(), timestamp(outbox.nextAttemptAt()),
            outbox.lastErrorCategory(), timestamp(outbox.failedAt()), outbox.redriveCount());
    }

    @Override
    public Optional<AccountReservationCommitCommand> findReservationCommit(UUID commandId) {
        return jdbc.query("""
            SELECT command_id, reservation_id, correlation_id, created_at, completed_at, attempts
            FROM account_reservation_commit_outbox WHERE command_id = ?
            """, RESERVATION_MAPPER, commandId).stream().findFirst();
    }

    @Override
    public void insertReservationCommit(AccountReservationCommitCommand command) {
        insert(command.commandId(), "reservation commit", """
                INSERT INTO account_reservation_commit_outbox (
                    command_id, reservation_id, correlation_id, created_at, completed_at, attempts)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """,
            command.commandId(), command.reservationId(), command.correlationId(),
            timestamp(command.createdAt()), timestamp(command.completedAt()), command.attempts());
    }

    @Override
    public Optional<AccountNotificationOutbox> findNotificationOutbox(UUID eventId) {
        return jdbc.query("""
            SELECT event_id, operation_id, correlation_id, client_id, account_id, event_type, occurred_at,
                   deduplication_key, delivery_state, attempt_count, created_at, available_at,
                   last_attempt_at, delivered_at
            FROM account_notification_outbox WHERE event_id = ?
            """, NOTIFICATION_MAPPER, eventId).stream().findFirst();
    }

    @Override
    public void insertNotificationOutbox(AccountNotificationOutbox outbox) {
        insert(outbox.eventId(), "notification outbox", """
                INSERT INTO account_notification_outbox (
                    event_id, operation_id, correlation_id, client_id, account_id, event_type, occurred_at,
                    deduplication_key, delivery_state, attempt_count, created_at, available_at,
                    last_attempt_at, delivered_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """,
            outbox.eventId(), outbox.operationId(), outbox.correlationId(), outbox.clientId(),
            outbox.accountId(), outbox.eventType().name(), timestamp(outbox.occurredAt()),
            outbox.deduplicationKey(), outbox.deliveryState().name(), outbox.attemptCount(),
            timestamp(outbox.createdAt()), timestamp(outbox.availableAt()),
            timestamp(outbox.lastAttemptAt()), timestamp(outbox.deliveredAt()));
    }

    private void insert(UUID identifier, String rowType, String sql, Object... arguments) {
        try {
            requireInserted(jdbc.update(sql, arguments), identifier, rowType);
        } catch (DataIntegrityViolationException violation) {
            throw new AccountMigrationConflictException(identifier.toString(),
                "target " + rowType + " insert rejected for " + identifier);
        }
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant == null ? null : instant.atOffset(java.time.ZoneOffset.UTC);
    }

    private static void requireInserted(int inserted, UUID identifier, String rowType) {
        if (inserted != 1) {
            throw new AccountMigrationConflictException(identifier.toString(),
                "target " + rowType + " already exists: " + identifier);
        }
    }

    private static final RowMapper<Account> ACCOUNT_MAPPER = (ResultSet resultSet, int rowNum) -> {
        LocalDate openingDate = resultSet.getObject("opening_date", LocalDate.class);
        return Account.reconstruct(
            resultSet.getObject("account_id", UUID.class),
            resultSet.getObject("client_id", UUID.class),
            resultSet.getString("legal_entity_id"),
            resultSet.getString("account_type"),
            resultSet.getString("account_status"),
            openingDate,
            resultSet.getBigDecimal("initial_deposit"),
            resultSet.getString("currency"),
            resultSet.getString("branch_id"),
            instant(resultSet, "created_at"),
            instant(resultSet, "deleted_at"),
            resultSet.getLong("record_version"));
    };

    private static final RowMapper<AccountAuditOutbox> AUDIT_MAPPER = (resultSet, rowNum) ->
        AccountAuditOutbox.reconstruct(
            resultSet.getObject("event_id", UUID.class), resultSet.getString("operation_id"),
            resultSet.getString("correlation_id"), resultSet.getString("actor_id"),
            resultSet.getObject("client_id", UUID.class), resultSet.getObject("account_id", UUID.class),
            resultSet.getString("action"), resultSet.getString("outcome"), instant(resultSet, "occurred_at"),
            instant(resultSet, "delivered_at"), resultSet.getInt("attempts"),
            AccountAuditDeliveryStatus.valueOf(resultSet.getString("delivery_status")),
            instant(resultSet, "next_attempt_at"), resultSet.getString("last_error_category"),
            instant(resultSet, "failed_at"), resultSet.getInt("redrive_count"));

    private static final RowMapper<AccountReservationCommitCommand> RESERVATION_MAPPER = (resultSet, rowNum) ->
        AccountReservationCommitCommand.reconstruct(
            resultSet.getObject("command_id", UUID.class), resultSet.getObject("reservation_id", UUID.class),
            resultSet.getString("correlation_id"), instant(resultSet, "created_at"),
            instant(resultSet, "completed_at"), resultSet.getInt("attempts"));

    private static final RowMapper<AccountNotificationOutbox> NOTIFICATION_MAPPER = (resultSet, rowNum) ->
        AccountNotificationOutbox.reconstruct(
            resultSet.getObject("event_id", UUID.class), resultSet.getString("operation_id"),
            resultSet.getString("correlation_id"), resultSet.getObject("client_id", UUID.class),
            resultSet.getObject("account_id", UUID.class),
            AccountNotificationEventType.valueOf(resultSet.getString("event_type")),
            instant(resultSet, "occurred_at"), resultSet.getString("deduplication_key"),
            AccountNotificationDeliveryState.valueOf(resultSet.getString("delivery_state")),
            resultSet.getInt("attempt_count"), instant(resultSet, "created_at"),
            instant(resultSet, "available_at"), instant(resultSet, "last_attempt_at"),
            instant(resultSet, "delivered_at"));

    private static Instant instant(ResultSet resultSet, String column) throws SQLException {
        OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}

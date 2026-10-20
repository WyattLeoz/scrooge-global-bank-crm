package com.scrooge.crm.clientmanagement.domain.migration;

import java.util.List;

/**
 * Read-only view of the retired Account Management database for the one-shot account cutover.
 *
 * <p>
 * The implementation reads every list from a single repeatable snapshot so counts and content
 * digests are stable for the whole run even if the source keeps changing. It is used only by the
 * migration command; it must never become a long-lived runtime dependency, and
 * {@link #close()} must release the source connection and any snapshot resources.
 */
public interface AccountMigrationSource extends AutoCloseable {

    /** Stable source-system identifier recorded in the migration ledger and manifest. */
    String sourceSystem();

    /** Legal entity of the source deployment; accounts from another entity are rejected. */
    String legalEntityId();

    /** Every account in the snapshot, ordered deterministically by {@code account_id}. */
    List<AccountSourceRow> accounts();

    /** Every audit-delivery row in the snapshot, ordered deterministically by {@code event_id}. */
    List<AccountAuditSourceRow> auditOutbox();

    /** Reservation-commit coordination rows, ordered deterministically by {@code command_id}. */
    List<AccountReservationSourceRow> reservationOutbox();

    /** Notification-intent rows if the source deployment recorded them; otherwise empty. */
    List<AccountNotificationSourceRow> notificationOutbox();

    @Override
    void close();
}

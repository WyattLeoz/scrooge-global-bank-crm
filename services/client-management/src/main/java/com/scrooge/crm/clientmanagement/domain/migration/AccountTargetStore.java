package com.scrooge.crm.clientmanagement.domain.migration;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountReservationCommitCommand;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutbox;
import java.util.Optional;
import java.util.UUID;

/**
 * Target-side writes for the account cutover. Every method is invoked inside the caller's controlled
 * target transaction boundary, so an account row is never left without its ledger evidence.
 *
 * <p>
 * Inserts are identifier-preserving: records are rebuilt verbatim from the source snapshot rather
 * than re-derived, and there is no update method, so a conflicting row can only abort the run, never
 * be overwritten.
 */
public interface AccountTargetStore {

    Optional<Account> findAccount(UUID accountId);

    void insertAccount(Account account);

    Optional<AccountAuditOutbox> findAuditOutbox(UUID eventId);

    void insertAuditOutbox(AccountAuditOutbox outbox);

    Optional<AccountReservationCommitCommand> findReservationCommit(UUID commandId);

    void insertReservationCommit(AccountReservationCommitCommand command);

    Optional<AccountNotificationOutbox> findNotificationOutbox(UUID eventId);

    void insertNotificationOutbox(AccountNotificationOutbox outbox);
}

package com.scrooge.crm.clientmanagement.domain.account;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationEventType;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists a new account together with its audit intent, notification intent, and durable
 * reservation-commit intent in a single database transaction, ported from Account Management's
 * {@code AccountCreationStore}. The {@code account_audit_outbox} row for
 * {@code (operationId, ACCOUNT_CREATED, actorId)} is the idempotency ledger for account creation.
 */
@Service
public class AccountCreationStore {

    private static final String ACCOUNT_CREATED = "ACCOUNT_CREATED";
    private static final String SUCCEEDED = "SUCCEEDED";

    private final AccountRepository accounts;
    private final AccountAuditOutboxRepository audits;
    private final AccountNotificationOutboxRepository notifications;
    private final AccountReservationCommitCommandRepository reservationCommits;
    private final Clock clock;

    public AccountCreationStore(
        AccountRepository accounts,
        AccountAuditOutboxRepository audits,
        AccountNotificationOutboxRepository notifications,
        AccountReservationCommitCommandRepository reservationCommits,
        Clock clock
    ) {
        this.accounts = accounts;
        this.audits = audits;
        this.notifications = notifications;
        this.reservationCommits = reservationCommits;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Optional<Account> findReplay(String operationId, UUID actorId, UUID expectedClientId) {
        return audits.findByOperationIdAndActionAndActorId(operationId, ACCOUNT_CREATED, actorId.toString())
            .map(event -> {
                if (!event.clientId().equals(expectedClientId)) {
                    throw DomainException.idempotencyConflict();
                }
                return ActiveAccount.find(accounts, event.accountId());
            });
    }

    @Transactional
    public Account persist(
        CreateAccountCommand command,
        Actor actor,
        String correlationId,
        String operationId,
        UUID reservationId
    ) {
        var now = clock.instant();
        var account = new Account(
            UUID.randomUUID(),
            command.clientId(),
            actor.legalEntityId(),
            command.accountType(),
            command.accountStatus(),
            command.openingDate(),
            command.initialDeposit(),
            command.currency(),
            command.branchId(),
            now
        );
        Account saved = accounts.saveAndFlush(account);
        audits.save(new AccountAuditOutbox(
            UUID.randomUUID(),
            operationId,
            correlationId,
            actor.userId().toString(),
            command.clientId(),
            saved.accountId(),
            ACCOUNT_CREATED,
            SUCCEEDED,
            now
        ));
        notifications.save(new AccountNotificationOutbox(
            AccountNotificationEventType.ACCOUNT_CREATED,
            command.clientId(),
            saved.accountId(),
            operationId,
            correlationId,
            now
        ));
        reservationCommits.save(new AccountReservationCommitCommand(
            UUID.randomUUID(),
            reservationId,
            correlationId,
            now
        ));
        return saved;
    }
}

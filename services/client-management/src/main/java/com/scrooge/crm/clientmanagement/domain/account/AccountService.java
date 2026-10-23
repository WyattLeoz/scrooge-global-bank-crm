package com.scrooge.crm.clientmanagement.domain.account;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.account.ClientAccountCoordinationPort;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationEventType;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Client Management account application service. Ported from Account Management's
 * {@code AccountService}; cross-service eligibility, reservation, and access-decision calls are
 * replaced by the local {@link ClientAccountCoordinationPort}.
 *
 * <p>
 * Audit and notification intent are committed in the same database transaction as each account
 * mutation, and the account-creation idempotency (operation key) and reservation coordination
 * semantics are preserved.
 *
 * <p>
 * Account soft deletion is a local state transition. Following the consolidation design, an account
 * with transaction history is <em>not</em> vetoed: the account is marked deleted while its
 * immutable transactions retain their foreign-key relationship. The former unresolved
 * {@code TransactionReferencePort} check is therefore not applied.
 */
@Service
public class AccountService {

    private static final String ACCOUNT_DELETED = "ACCOUNT_DELETED";
    private static final String ACCOUNT_READ = "ACCOUNT_READ";
    private static final String ACCOUNTS_LISTED = "ACCOUNTS_LISTED";
    private static final String SUCCEEDED = "SUCCEEDED";

    private final AccountRepository accounts;
    private final AccountAuditOutboxRepository audits;
    private final AccountNotificationOutboxRepository notifications;
    private final AccountCreationStore creationStore;
    private final ClientAccountCoordinationPort clients;
    private final Clock clock;

    public AccountService(
        AccountRepository accounts,
        AccountAuditOutboxRepository audits,
        AccountNotificationOutboxRepository notifications,
        AccountCreationStore creationStore,
        ClientAccountCoordinationPort clients,
        Clock clock
    ) {
        this.accounts = accounts;
        this.audits = audits;
        this.notifications = notifications;
        this.creationStore = creationStore;
        this.clients = clients;
        this.clock = clock;
    }

    public Account create(CreateAccountCommand command, Actor actor, String correlationId, String operationId) {
        actor.requireAgent();
        var eligibility = clients.checkEligibility(
            command.clientId(),
            actor.userId().toString(),
            actor.legalEntityId(),
            correlationId
        );
        if (!eligibility.eligible()) {
            throw DomainException.accountClientNotFound();
        }

        var replay = creationStore.findReplay(operationId, actor.userId(), command.clientId());
        if (replay.isPresent()) {
            return replay.get();
        }

        var reservation = clients.acquireReservation(
            command.clientId(),
            actor.userId().toString(),
            actor.legalEntityId(),
            operationId,
            correlationId
        );
        try {
            return creationStore.persist(command, actor, correlationId, operationId, reservation.reservationId());
        } catch (RuntimeException persistenceFailure) {
            try {
                clients.releaseReservation(reservation.reservationId(), "ACCOUNT_CREATION_FAILED", correlationId);
            } catch (RuntimeException releaseFailure) {
                persistenceFailure.addSuppressed(releaseFailure);
            }
            throw persistenceFailure;
        }
    }

    @Transactional
    public Page<Account> list(UUID clientId, Pageable page, Actor actor, String correlationId) {
        clients.authorizeRead(clientId, actor, correlationId);
        var result = accounts.findByLegalEntityIdAndClientIdAndDeletedAtIsNull(actor.legalEntityId(), clientId, page);
        audits.save(auditEvent(
            UUID.randomUUID().toString(), correlationId, actor, clientId, null, ACCOUNTS_LISTED, clock.instant()));
        return result;
    }

    @Transactional
    public Account get(UUID accountId, Actor actor, String correlationId) {
        var account = ActiveAccount.find(accounts, accountId);
        clients.authorizeRead(account.clientId(), actor, correlationId);
        if (!actor.legalEntityId().equals(account.legalEntityId())) {
            throw DomainException.accountNotFound();
        }
        audits.save(auditEvent(
            UUID.randomUUID().toString(), correlationId, actor, account.clientId(), accountId, ACCOUNT_READ, clock.instant()));
        return account;
    }

    @Transactional
    public void delete(UUID accountId, Actor actor, String correlationId, String operationId) {
        actor.requireAgent();
        var account = accounts.findIncludingDeleted(accountId).orElseThrow(DomainException::accountNotFound);
        clients.authorize(
            account.clientId(),
            actor.userId().toString(),
            actor.legalEntityId(),
            ClientAccessAction.DELETE_ACCOUNT,
            correlationId
        );
        if (account.deletedAt() != null) {
            return;
        }

        var now = clock.instant();
        account.delete(now);
        accounts.saveAndFlush(account);
        audits.save(auditEvent(
            operationId, correlationId, actor, account.clientId(), accountId, ACCOUNT_DELETED, now));
        notifications.save(new AccountNotificationOutbox(
            AccountNotificationEventType.ACCOUNT_DELETED,
            account.clientId(),
            accountId,
            operationId,
            correlationId,
            now
        ));
    }

    private AccountAuditOutbox auditEvent(
        String operationId,
        String correlationId,
        Actor actor,
        UUID clientId,
        UUID accountId,
        String action,
        Instant occurredAt
    ) {
        return new AccountAuditOutbox(
            UUID.randomUUID(),
            operationId,
            correlationId,
            actor.userId().toString(),
            clientId,
            accountId,
            action,
            SUCCEEDED,
            occurredAt
        );
    }
}

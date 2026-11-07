package com.scrooge.crm.clientmanagement.domain.transaction;

import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecision;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccountAccessEvaluator;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.shared.ReplicaReads;
import java.time.Clock;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;

/**
 * Read-only transaction history application service.
 *
 * <p>
 * Every read enforces assigned-Agent or administrator read access on the owning client through the local
 * {@link ClientAccountAccessEvaluator} policy. A denied read, and a read whose resource cannot be
 * resolved in this legal entity, are reported as {@link DomainException#transactionInaccessible()} so the
 * API returns an indistinguishable {@code 404}.
 *
 * <p>
 * Every read, granted or denied, commits its audit intent ({@link TransactionReadAuditRecorder}) in a
 * transaction of its own before the response is returned. A resolved read whose client access is denied
 * records denial evidence; a read whose account or transaction cannot be resolved in this deployment
 * records a resource-scoped denial. Authorization-dependency failures are recorded by the security filter.
 *
 * <p>
 * The access check and the audit record use the writer. Only the page of transactions is read from the
 * Aurora reader ({@link ReplicaReads}), so a list may miss a transaction imported in the last few
 * seconds. A single transaction's detail is read from the writer.
 *
 * <p>
 * These methods deliberately run without a transaction of their own: each lookup, the page read and the
 * audit take one connection and give it back. Wrapped in one, a request held its writer connection while
 * the audit took a second, and a burst that took every connection for the outer transaction left none
 * for the audits, so requests waited out the pool timeout and failed. Nothing here needs the steps to be
 * atomic: they only read, and the audit already commits on its own. Under PostgreSQL's READ COMMITTED
 * each statement saw its own snapshot anyway.
 *
 * <p>
 * Pages are cached ({@link TransactionPageCache}) only after the access check has passed, and that check
 * runs on every request, cached page or not; every read is audited either way.
 */
@Service
public class TransactionQueryService {

    static final String CLIENT_UNAVAILABLE = "CLIENT_UNAVAILABLE";

    private final BankTransactionRepository transactions;
    private final AccountRepository accounts;
    private final ClientRepository clients;
    private final TransactionReadAuditRecorder readAudit;
    private final AuthorizationAuditRecorder authorizationAudit;
    private final LegalEntityContext legalEntity;
    private final Clock clock;
    private final ReplicaReads replica;
    private final TransactionPageCache pages;

    public TransactionQueryService(
        BankTransactionRepository transactions,
        AccountRepository accounts,
        ClientRepository clients,
        TransactionReadAuditRecorder readAudit,
        AuthorizationAuditRecorder authorizationAudit,
        LegalEntityContext legalEntity,
        Clock clock,
        ReplicaReads replica,
        TransactionPageCache pages
    ) {
        this.transactions = transactions;
        this.accounts = accounts;
        this.clients = clients;
        this.readAudit = readAudit;
        this.authorizationAudit = authorizationAudit;
        this.legalEntity = legalEntity;
        this.clock = clock;
        this.replica = replica;
        this.pages = pages;
    }

    public TransactionPageResult listClientTransactions(
        UUID clientId,
        TransactionFilter filter,
        TransactionSort sort,
        int page,
        int size,
        Actor actor,
        String correlationId
    ) {
        if (!authorize(clientId, actor, ClientAccessAction.READ_CLIENT_TRANSACTIONS)) {
            readAudit.record(new TransactionReadIntent(actorReference(actor),
                TransactionReadAction.TRANSACTIONS_LISTED, TransactionReadAuditOutcome.DENIED,
                CLIENT_UNAVAILABLE, clientId, null, null, correlationId));
            throw DomainException.transactionInaccessible();
        }
        var result = cachedPage(TransactionPageKey.client(legalEntity.id(), clientId, filter, sort, page, size),
            () -> transactions.findAll(
                TransactionHistorySpecification.forClient(clientId, legalEntity.id(), filter),
                sort.toPageable(page, size)));
        readAudit.record(new TransactionReadIntent(actorReference(actor),
            TransactionReadAction.TRANSACTIONS_LISTED, TransactionReadAuditOutcome.SUCCEEDED,
            null, clientId, null, null, correlationId));
        return result;
    }

    public TransactionPageResult listAccountTransactions(
        UUID accountId,
        TransactionFilter filter,
        TransactionSort sort,
        int page,
        int size,
        Actor actor,
        String correlationId
    ) {
        // The account is resolved including a soft-deleted record: historical transactions remain
        // readable through a soft-deleted account while the client is accessible to the Agent.
        var account = accounts.findIncludingDeleted(accountId)
            .filter(candidate -> legalEntity.id().equals(candidate.legalEntityId()));
        if (account.isEmpty()) {
            readAudit.recordResourceUnavailable(actorReference(actor), null, accountId, null, correlationId);
            throw DomainException.transactionInaccessible();
        }

        UUID clientId = account.get().clientId();
        if (!authorize(clientId, actor, ClientAccessAction.READ_ACCOUNT_TRANSACTIONS)) {
            readAudit.record(new TransactionReadIntent(actorReference(actor),
                TransactionReadAction.TRANSACTIONS_LISTED, TransactionReadAuditOutcome.DENIED,
                CLIENT_UNAVAILABLE, clientId, accountId, null, correlationId));
            throw DomainException.transactionInaccessible();
        }
        var result = cachedPage(TransactionPageKey.account(legalEntity.id(), accountId, filter, sort, page, size),
            () -> transactions.findAll(
                TransactionHistorySpecification.forAccount(accountId, clientId, legalEntity.id(), filter),
                sort.toPageable(page, size)));
        readAudit.record(new TransactionReadIntent(actorReference(actor),
            TransactionReadAction.TRANSACTIONS_LISTED, TransactionReadAuditOutcome.SUCCEEDED,
            null, clientId, accountId, null, correlationId));
        return result;
    }

    public BankTransaction getTransaction(UUID transactionId, Actor actor, String correlationId) {
        var transaction = transactions
            .findByTransactionIdAndLegalEntityId(transactionId, legalEntity.id())
            .orElse(null);
        if (transaction == null) {
            // The transaction is absent or belongs to another legal entity. No client can be
            // resolved, so the denial is scoped to the resource that could not be identified, while
            // generic authorization evidence is retained for the identifier-less lookup.
            readAudit.recordResourceUnavailable(actorReference(actor), null, null, transactionId, correlationId);
            authorizationAudit.record(actorReference(actor), correlationId, AuthorizationAuditOutcome.DENIED,
                TransactionReadAuditRecorder.RESOURCE_UNAVAILABLE);
            throw DomainException.transactionInaccessible();
        }
        if (!authorize(transaction.clientId(), actor, ClientAccessAction.READ_TRANSACTION)) {
            readAudit.record(new TransactionReadIntent(actorReference(actor),
                TransactionReadAction.TRANSACTION_READ, TransactionReadAuditOutcome.DENIED,
                CLIENT_UNAVAILABLE, transaction.clientId(), transaction.accountId(), transactionId, correlationId));
            throw DomainException.transactionInaccessible();
        }
        readAudit.record(new TransactionReadIntent(actorReference(actor),
            TransactionReadAction.TRANSACTION_READ, TransactionReadAuditOutcome.SUCCEEDED,
            null, transaction.clientId(), transaction.accountId(), transactionId, correlationId));
        return transaction;
    }

    /** Call only after the access check: a cached page is returned to whoever reaches this point. */
    private TransactionPageResult cachedPage(TransactionPageKey key, Supplier<Page<BankTransaction>> query) {
        return pages.get(key).orElseGet(() -> {
            TransactionPageResult page = TransactionPageResult.from(replica.read(query), key.page(), key.size());
            pages.put(key, page);
            return page;
        });
    }

    private boolean authorize(UUID clientId, Actor actor, ClientAccessAction action) {
        ClientAccessDecision decision = ClientAccountAccessEvaluator.evaluate(
            clients,
            clientId,
            actor.userId().toString(),
            actor.legalEntityId(),
            actor.role(),
            action,
            clock.instant()
        );
        return decision.allowed();
    }

    /**
     * The CRM user identifier is the authoritative actor for audit evidence; the token subject is
     * only a stable reference for the token itself and is not used as an audit actor.
     */
    private static String actorReference(Actor actor) {
        return actor.userId().toString();
    }
}

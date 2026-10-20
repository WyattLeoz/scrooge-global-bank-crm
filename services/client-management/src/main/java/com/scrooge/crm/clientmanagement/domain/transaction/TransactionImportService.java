package com.scrooge.crm.clientmanagement.domain.transaction;

import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.account.IsoCurrency;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies one source-banking transaction to Client Management storage. The
 * {@code (sourceSystem, bankTransactionId)} pair is the idempotency key: replaying identical source
 * data is a no-op, and a demonstrably newer source change updates source-owned fields without
 * changing the CRM UUID or the client/account association.
 *
 * <p>
 * Validation enforces that the record belongs to this deployment's legal entity, the client exists,
 * and the account belongs to that client (proven against {@link AccountRepository}). A soft-deleted
 * account blocks newly imported transactions but still accepts corrections to an existing source
 * transaction. Association changes and non-newer (stale or contradictory) source changes are
 * rejected rather than silently applied.
 */
@Service
public class TransactionImportService {

    private final ClientRepository clients;
    private final AccountRepository accounts;
    private final BankTransactionRepository transactions;
    private final LegalEntityContext legalEntity;
    private final Clock clock;

    public TransactionImportService(
        ClientRepository clients,
        AccountRepository accounts,
        BankTransactionRepository transactions,
        LegalEntityContext legalEntity,
        Clock clock
    ) {
        this.clients = clients;
        this.accounts = accounts;
        this.transactions = transactions;
        this.legalEntity = legalEntity;
        this.clock = clock;
    }

    @Transactional
    public TransactionImportOutcome apply(SourceTransaction source) {
        var rejection = validate(source);
        if (rejection != null) {
            return rejection;
        }

        var existing = transactions
            .findBySourceSystemAndBankTransactionId(source.sourceSystem(), source.bankTransactionId());

        if (existing.isEmpty()) {
            BankTransaction created = BankTransaction.create(source, legalEntity.id(), clock.instant());
            transactions.saveAndFlush(created);
            return new TransactionImportOutcome.Accepted(created.transactionId(), true);
        }

        BankTransaction current = existing.get();

        if (!current.clientId().equals(source.clientId()) || !current.accountId().equals(source.accountId())) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.ASSOCIATION_CONFLICT,
                "source change moved an existing transaction to another client or account"
            );
        }

        if (current.matchesSource(source)) {
            return new TransactionImportOutcome.Replayed(current.transactionId());
        }

        if (!current.isDemonstrablyNewer(source.sourceUpdatedAt())) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.STALE_SOURCE_CHANGE,
                "source change is not demonstrably newer than the stored representation"
            );
        }

        current.applySourceUpdate(source, clock.instant());
        transactions.saveAndFlush(current);
        return new TransactionImportOutcome.Accepted(current.transactionId(), false);
    }

    private TransactionImportOutcome validate(SourceTransaction source) {
        if (source.sourceSystem() == null || source.sourceSystem().isBlank()
            || source.bankTransactionId() == null || source.bankTransactionId().isBlank()) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.MISSING_REQUIRED_FIELD, "source system and bank transaction ID are required");
        }
        if (source.clientId() == null) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.UNKNOWN_CLIENT, "client identifier is missing");
        }
        if (source.accountId() == null) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.MISSING_REQUIRED_FIELD, "account identifier is missing");
        }
        if (!legalEntity.id().equals(source.legalEntityId())) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.LEGAL_ENTITY_MISMATCH,
                "transaction is tagged for a different legal entity");
        }
        var client = clients.findByClientId(source.clientId());
        if (client.isEmpty()) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.UNKNOWN_CLIENT, "client does not exist");
        }
        if (!legalEntity.id().equals(client.get().legalEntityId())) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.UNKNOWN_CLIENT, "client is not in this deployment's legal entity");
        }

        if (source.type() == null || source.status() == null || source.occurredAt() == null) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.MISSING_REQUIRED_FIELD,
                "transaction type, status, and occurredAt are required");
        }
        try {
            TransactionMoney.of(source.amount());
        } catch (IllegalArgumentException moneyFailure) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.INVALID_MONEY, moneyFailure.getMessage());
        }
        try {
            IsoCurrency.of(source.currency());
        } catch (IllegalArgumentException currencyFailure) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.INVALID_CURRENCY, currencyFailure.getMessage());
        }

        var account = accounts.findIncludingDeleted(source.accountId());
        if (account.isEmpty()) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.UNKNOWN_ACCOUNT, "account does not exist");
        }
        if (!account.get().clientId().equals(source.clientId())) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.CLIENT_ACCOUNT_MISMATCH, "account does not belong to the client");
        }
        if (!account.get().currency().equals(source.currency())) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.CURRENCY_MISMATCH, "currency does not match the account currency");
        }

        boolean isCorrection = transactions
            .findBySourceSystemAndBankTransactionId(source.sourceSystem(), source.bankTransactionId())
            .isPresent();
        if (account.get().isDeleted() && !isCorrection) {
            return new TransactionImportOutcome.Rejected(
                TransactionRejectionReason.ACCOUNT_DELETED, "soft-deleted account cannot receive new transactions");
        }
        return null;
    }
}

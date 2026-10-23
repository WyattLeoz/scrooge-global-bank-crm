package com.scrooge.crm.clientmanagement.domain.account;

import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import java.util.UUID;

/**
 * Single source of truth for resolving an account that has not been soft-deleted. Both
 * {@link AccountService} and {@link AccountCreationStore} use it so the "active account" rule is
 * defined once.
 */
final class ActiveAccount {

    private ActiveAccount() {
    }

    static Account find(AccountRepository accounts, UUID accountId) {
        return accounts.findById(accountId)
            .filter(account -> account.deletedAt() == null)
            .orElseThrow(DomainException::accountNotFound);
    }
}

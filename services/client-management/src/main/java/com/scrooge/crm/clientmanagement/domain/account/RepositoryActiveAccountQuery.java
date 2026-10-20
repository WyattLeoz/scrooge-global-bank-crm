package com.scrooge.crm.clientmanagement.domain.account;

import java.util.UUID;
import org.springframework.stereotype.Component;

/** Answers the client-deletion guard from the combined service's local account repository. */
@Component
public class RepositoryActiveAccountQuery implements ActiveAccountQuery {

    private final AccountRepository accounts;

    public RepositoryActiveAccountQuery(AccountRepository accounts) {
        this.accounts = accounts;
    }

    @Override
    public boolean hasActiveAccounts(UUID clientId) {
        return accounts.countByClientIdAndDeletedAtIsNull(clientId) > 0;
    }
}

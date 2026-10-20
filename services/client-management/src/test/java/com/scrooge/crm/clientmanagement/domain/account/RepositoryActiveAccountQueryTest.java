package com.scrooge.crm.clientmanagement.domain.account;

import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.account.RepositoryActiveAccountQuery;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RepositoryActiveAccountQueryTest {

    @Test
    void reportsWhetherTheLocalRepositoryContainsActiveAccounts() {
        AccountRepository accounts = mock(AccountRepository.class);
        UUID clientId = UUID.randomUUID();
        RepositoryActiveAccountQuery query = new RepositoryActiveAccountQuery(accounts);

        when(accounts.countByClientIdAndDeletedAtIsNull(clientId)).thenReturn(2L);
        assertThat(query.hasActiveAccounts(clientId)).isTrue();

        when(accounts.countByClientIdAndDeletedAtIsNull(clientId)).thenReturn(0L);
        assertThat(query.hasActiveAccounts(clientId)).isFalse();
    }
}

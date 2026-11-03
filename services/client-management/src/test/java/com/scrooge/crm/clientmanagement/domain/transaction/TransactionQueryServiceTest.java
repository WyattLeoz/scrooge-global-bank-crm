package com.scrooge.crm.clientmanagement.domain.transaction;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransactionRepository;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionFilter;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageResult;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionQueryService;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionReadAction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionReadIntent;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionSort;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TransactionQueryServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-10T00:00:00Z");
    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final UUID CLIENT_ID = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");
    private static final UUID OTHER_CLIENT_ID = UUID.fromString("a47ac10b-58cc-4372-a567-0e02b2c3d111");
    private static final UUID ACCOUNT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID TRANSACTION_ID = UUID.fromString("3f2504e0-4f89-41d3-9a0c-0305e82c3301");

    private final BankTransactionRepository transactions = mock(BankTransactionRepository.class);
    private final AccountRepository accounts = mock(AccountRepository.class);
    private final ClientRepository clients = mock(ClientRepository.class);
    private final TransactionReadAuditRecorder readAudit = mock(TransactionReadAuditRecorder.class);
    private final AuthorizationAuditRecorder authorizationAudit = mock(AuthorizationAuditRecorder.class);

    private final TransactionQueryService service = new TransactionQueryService(
        transactions, accounts, clients, readAudit, authorizationAudit,
        new LegalEntityContext(ENTITY), Clock.fixed(NOW, ZoneOffset.UTC),
        com.scrooge.crm.clientmanagement.domain.shared.ReplicaReads.direct(), TransactionPageCache.none()
    );

    private final Actor agent = new Actor("agent-123", "refresh-family-123", NOW.minusSeconds(60),
        "test-frontend-client", Set.of("client-management/clients.read"), AGENT_USER_ID, ENTITY);

    @BeforeEach
    void ownerIsAssigned() {
        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            eq(ENTITY), eq(AGENT_USER_ID.toString()), eq(CLIENT_ID), any()))
            .thenReturn(Optional.of(mock(Client.class)));
    }

    @Test
    void clientHistoryAppliesFiltersSortAndPageBoundariesAndAuditsSuccess() {
        BankTransaction transaction = transaction(CLIENT_ID, ACCOUNT_ID);
        when(transactions.findAll(any(Specification.class), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(transaction)));

        var filter = new TransactionFilter(TransactionStatus.COMPLETED, TransactionType.DEPOSIT,
            NOW.minusSeconds(3600), NOW);
        TransactionPageResult result = service.listClientTransactions(
            CLIENT_ID, filter, TransactionSort.defaultSort(), 0, 50, agent, "corr-1");

        assertThat(result.items()).containsExactly(transaction);
        assertThat(result.page()).isZero();
        assertThat(result.size()).isEqualTo(50);
        assertThat(result.totalElements()).isEqualTo(1);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(transactions).findAll(any(Specification.class), pageable.capture());
        assertThat(pageable.getValue().getSort().getOrderFor(TransactionSort.SECONDARY_FIELD)).isNotNull();

        verify(readAudit).record(new TransactionReadIntent(AGENT_USER_ID.toString(),
            TransactionReadAction.TRANSACTIONS_LISTED, TransactionReadAuditOutcome.SUCCEEDED,
            null, CLIENT_ID, null, null, "corr-1"));
    }

    @Test
    void unassignedAgentIsDeniedIndistinguishablyAndAudited() {
        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            eq(ENTITY), eq(AGENT_USER_ID.toString()), eq(OTHER_CLIENT_ID), any()))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listClientTransactions(
            OTHER_CLIENT_ID, TransactionFilter.none(), TransactionSort.defaultSort(), 0, 50, agent, "corr-2"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.RESOURCE_NOT_FOUND);

        verify(transactions, never()).findAll(any(Specification.class), any(Pageable.class));
        verify(readAudit).record(new TransactionReadIntent(AGENT_USER_ID.toString(),
            TransactionReadAction.TRANSACTIONS_LISTED, TransactionReadAuditOutcome.DENIED,
            TransactionQueryService.CLIENT_UNAVAILABLE, OTHER_CLIENT_ID, null, null, "corr-2"));
    }

    @Test
    void accountHistoryIncludesSoftDeletedAccountForAssignedAgent() {
        Account deleted = deletedAccount(ACCOUNT_ID, CLIENT_ID);
        when(accounts.findIncludingDeleted(ACCOUNT_ID)).thenReturn(Optional.of(deleted));
        BankTransaction transaction = transaction(CLIENT_ID, ACCOUNT_ID);
        when(transactions.findAll(any(Specification.class), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(transaction)));

        TransactionPageResult result = service.listAccountTransactions(
            ACCOUNT_ID, TransactionFilter.none(), TransactionSort.defaultSort(), 0, 50, agent, "corr-3");

        assertThat(result.items()).containsExactly(transaction);
        verify(readAudit).record(new TransactionReadIntent(AGENT_USER_ID.toString(),
            TransactionReadAction.TRANSACTIONS_LISTED, TransactionReadAuditOutcome.SUCCEEDED,
            null, CLIENT_ID, ACCOUNT_ID, null, "corr-3"));
    }

    @Test
    void unknownAccountIsIndistinguishableFromAnInaccessibleOneAndAudited() {
        when(accounts.findIncludingDeleted(ACCOUNT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listAccountTransactions(
            ACCOUNT_ID, TransactionFilter.none(), TransactionSort.defaultSort(), 0, 50, agent, "corr-4"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.RESOURCE_NOT_FOUND);
        verify(readAudit).recordResourceUnavailable(AGENT_USER_ID.toString(), null, ACCOUNT_ID, null, "corr-4");
    }

    @Test
    void accountHistoryForAnotherClientsAccountIsDenied() {
        Account other = activeAccount(ACCOUNT_ID, OTHER_CLIENT_ID);
        when(accounts.findIncludingDeleted(ACCOUNT_ID)).thenReturn(Optional.of(other));

        assertThatThrownBy(() -> service.listAccountTransactions(
            ACCOUNT_ID, TransactionFilter.none(), TransactionSort.defaultSort(), 0, 50, agent, "corr-5"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.RESOURCE_NOT_FOUND);
        verify(readAudit).record(new TransactionReadIntent(AGENT_USER_ID.toString(),
            TransactionReadAction.TRANSACTIONS_LISTED, TransactionReadAuditOutcome.DENIED,
            TransactionQueryService.CLIENT_UNAVAILABLE, OTHER_CLIENT_ID, ACCOUNT_ID, null, "corr-5"));
    }

    @Test
    void detailForAssignedAgentReturnsTransactionAndAuditsSuccess() {
        BankTransaction transaction = transaction(CLIENT_ID, ACCOUNT_ID);
        when(transactions.findByTransactionIdAndLegalEntityId(TRANSACTION_ID, ENTITY))
            .thenReturn(Optional.of(transaction));

        BankTransaction result = service.getTransaction(TRANSACTION_ID, agent, "corr-6");

        assertThat(result).isSameAs(transaction);
        verify(readAudit).record(new TransactionReadIntent(AGENT_USER_ID.toString(),
            TransactionReadAction.TRANSACTION_READ, TransactionReadAuditOutcome.SUCCEEDED,
            null, CLIENT_ID, ACCOUNT_ID, TRANSACTION_ID, "corr-6"));
    }

    @Test
    void detailForCrossEntityTransactionIsIndistinguishableFromAbsence() {
        when(transactions.findByTransactionIdAndLegalEntityId(TRANSACTION_ID, ENTITY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getTransaction(TRANSACTION_ID, agent, "corr-7"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.RESOURCE_NOT_FOUND);
        verify(readAudit).recordResourceUnavailable(AGENT_USER_ID.toString(), null, null, TRANSACTION_ID, "corr-7");
        verify(authorizationAudit).record(eq(AGENT_USER_ID.toString()), eq("corr-7"),
            eq(AuthorizationAuditOutcome.DENIED), eq(TransactionReadAuditRecorder.RESOURCE_UNAVAILABLE));
    }

    @Test
    void detailForAnotherClientsTransactionIsDenied() {
        BankTransaction other = transaction(OTHER_CLIENT_ID, ACCOUNT_ID);
        when(transactions.findByTransactionIdAndLegalEntityId(TRANSACTION_ID, ENTITY)).thenReturn(Optional.of(other));

        assertThatThrownBy(() -> service.getTransaction(TRANSACTION_ID, agent, "corr-8"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.RESOURCE_NOT_FOUND);
        verify(readAudit).record(new TransactionReadIntent(AGENT_USER_ID.toString(),
            TransactionReadAction.TRANSACTION_READ, TransactionReadAuditOutcome.DENIED,
            TransactionQueryService.CLIENT_UNAVAILABLE, OTHER_CLIENT_ID, ACCOUNT_ID, TRANSACTION_ID, "corr-8"));
    }

    private static Account deletedAccount(UUID accountId, UUID clientId) {
        Account account = new Account(accountId, clientId, ENTITY, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), "SGD", "SG-01", NOW);
        account.delete(NOW.plusSeconds(1));
        return account;
    }

    private static Account activeAccount(UUID accountId, UUID clientId) {
        return new Account(accountId, clientId, ENTITY, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), "SGD", "SG-01", NOW);
    }

    private static BankTransaction transaction(UUID clientId, UUID accountId) {
        return BankTransaction.create("CORE_BANKING_SIMULATOR", "SIM-" + UUID.randomUUID(), clientId, accountId,
            ENTITY, TransactionType.DEPOSIT, new BigDecimal("1250.5000"), "SGD", NOW.minusSeconds(120),
            TransactionStatus.COMPLETED, NOW.minusSeconds(60), NOW);
    }
}

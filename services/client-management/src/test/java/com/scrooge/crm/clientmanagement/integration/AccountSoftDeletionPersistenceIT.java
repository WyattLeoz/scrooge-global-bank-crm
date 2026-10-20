package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.account.AccountService;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransactionRepository;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Application-level proof that account soft deletion (through {@link AccountService}) is a local
 * state transition: an account with immutable transaction history is soft-deleted rather than
 * vetoed, its transactions are retained, and audit and notification intent are written in the same
 * transaction as the account row. Docker-dependent.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class AccountSoftDeletionPersistenceIT {

    private static final String ENTITY = "SG-TEST-ENTITY";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    private final ClientRepository clients;
    private final AccountRepository accounts;
    private final AccountService accountService;
    private final AccountAuditOutboxRepository accountAudits;
    private final AccountNotificationOutboxRepository accountNotifications;
    private final BankTransactionRepository transactions;
    private final JdbcTemplate jdbc;

    @Autowired
    AccountSoftDeletionPersistenceIT(
        ClientRepository clients,
        AccountRepository accounts,
        AccountService accountService,
        AccountAuditOutboxRepository accountAudits,
        AccountNotificationOutboxRepository accountNotifications,
        BankTransactionRepository transactions,
        JdbcTemplate jdbc
    ) {
        this.clients = clients;
        this.accounts = accounts;
        this.accountService = accountService;
        this.accountAudits = accountAudits;
        this.accountNotifications = accountNotifications;
        this.transactions = transactions;
        this.jdbc = jdbc;
    }

    @Test
    void deletingAnAccountWithTransactionHistorySoftDeletesItAndRetainsHistory() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = persistClient(agentId);
        Account account = accounts.saveAndFlush(new Account(UUID.randomUUID(), clientId, ENTITY, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), "SGD", "SG-01", Instant.now()));

        BankTransaction transaction = BankTransaction.create("CORE-BANK", "BTX-" + account.accountId(),
            clientId, account.accountId(), ENTITY, TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD",
            Instant.parse("2026-10-01T10:00:00Z"), TransactionStatus.PENDING, null, Instant.now());
        transactions.saveAndFlush(transaction);

        Actor actor = new Actor("subject", "jti", Instant.now(), "client-id",
            Set.of("accounts.write"), agentId, ENTITY);

        // Reference-veto is gone: deletion succeeds even with transaction history present.
        assertThatCode(() -> accountService.delete(account.accountId(), actor, "corr", "del-op"))
            .doesNotThrowAnyException();

        Account deleted = accounts.findIncludingDeleted(account.accountId()).orElseThrow();
        assertThat(deleted.deletedAt()).isNotNull();
        // Immutable transaction history is retained with its foreign-key relationship intact.
        assertThat(transactions.countByAccountId(account.accountId())).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bank_transaction WHERE account_id = ?",
            Long.class, account.accountId())).isEqualTo(1L);

        // Audit and notification intent committed with the account mutation.
        assertThat(accountAudits.findByAccountIdOrderByOccurredAtAsc(account.accountId()))
            .extracting(AccountAuditOutbox::action)
            .contains("ACCOUNT_DELETED");
        assertThat(accountNotifications.findByAccountIdOrderByOccurredAtAsc(account.accountId()))
            .hasSize(1);
    }

    private UUID persistClient(UUID owningAgentId) {
        UUID clientId = UUID.randomUUID();
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"), new PersonName("Tan"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("jane.tan." + UUID.randomUUID() + "@example.com"),
            new PhoneNumber(uniquePhone()),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        Client client = Client.create(new ClientId(clientId), ENTITY, owningAgentId.toString(), profile, Instant.now());
        client.verify(owningAgentId.toString(), Instant.now());
        clients.saveAndFlush(client);
        return clientId;
    }

    private static String uniquePhone() {
        long suffix = Math.abs(UUID.randomUUID().getLeastSignificantBits()) % 100_000_000L;
        return String.format("+65%08d", suffix);
    }
}

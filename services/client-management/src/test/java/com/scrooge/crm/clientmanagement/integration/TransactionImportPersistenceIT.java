package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Database-level proof that direct inserts cannot violate transaction identity, ownership, money,
 * currency, immutability, or soft-deletion rules. Docker-dependent; executed when a container
 * runtime is available.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class TransactionImportPersistenceIT {

    private static final String ENTITY = "SG-TEST-ENTITY";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    private final ClientRepository clients;
    private final AccountRepository accounts;
    private final JdbcTemplate jdbc;

    @Autowired
    TransactionImportPersistenceIT(ClientRepository clients, AccountRepository accounts, JdbcTemplate jdbc) {
        this.clients = clients;
        this.accounts = accounts;
        this.jdbc = jdbc;
    }

    @Test
    void rejectsUnknownClientOrAccount() {
        UUID accountId = persistAccount(persistClient(), "SGD");

        assertThatThrownBy(() -> insertTransaction(UUID.randomUUID(), UUID.randomUUID(), accountId, "SGD", "DEPOSIT", "1.0000"))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertTransaction(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "SGD", "DEPOSIT", "1.0000"))
            .isInstanceOf(DataAccessException.class);
    }

    @Test
    void rejectsClientAccountMismatchAndInvalidMoneyAndCurrency() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId, "SGD");
        UUID otherClient = persistClient();

        assertThatThrownBy(() -> insertTransaction(UUID.randomUUID(), otherClient, accountId, "SGD", "DEPOSIT", "1.0000"))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertTransaction(UUID.randomUUID(), clientId, accountId, "SGD", "DEPOSIT", "0.0000"))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertTransaction(UUID.randomUUID(), clientId, accountId, "USD", "DEPOSIT", "1.0000"))
            .isInstanceOf(DataAccessException.class);
    }

    @Test
    void rejectsConflictingSourceIdentityAndAssociationChanges() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId, "SGD");
        jdbc.update("""
            INSERT INTO bank_transaction (transaction_id, source_system, bank_transaction_id, client_id, account_id,
                legal_entity_id, type, amount, currency, occurred_at, status, imported_at)
            VALUES (?, 'CORE-BANK', 'BTX-1', ?, ?, ?, 'DEPOSIT', 10.0000, 'SGD', NOW(), 'PENDING', NOW())
            """, UUID.randomUUID(), clientId, accountId, ENTITY);

        assertThatThrownBy(() -> jdbc.update("""
            INSERT INTO bank_transaction (transaction_id, source_system, bank_transaction_id, client_id, account_id,
                legal_entity_id, type, amount, currency, occurred_at, status, imported_at)
            VALUES (?, 'CORE-BANK', 'BTX-1', ?, ?, ?, 'DEPOSIT', 10.0000, 'SGD', NOW(), 'PENDING', NOW())
            """, UUID.randomUUID(), clientId, accountId, ENTITY)).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> jdbc.update("UPDATE bank_transaction SET account_id = ? WHERE bank_transaction_id = 'BTX-1'",
            UUID.randomUUID())).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM bank_transaction WHERE bank_transaction_id = 'BTX-1'"))
            .isInstanceOf(DataAccessException.class);
    }

    @Test
    void softDeletingAccountRetainsTransactionHistory() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId, "SGD");
        insertTransaction(UUID.randomUUID(), clientId, accountId, "SGD", "DEPOSIT", "10.0000");

        // Explicitly set deleted_at after created_at so the ck_bank_account_deleted check is satisfied
        // deterministically (NOW() can be marginally earlier than created_at within a test transaction).
        jdbc.update("""
            UPDATE bank_account SET deleted_at = created_at + INTERVAL '1 second' WHERE account_id = ?
            """, accountId);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM bank_transaction WHERE account_id = ?", Long.class, accountId))
            .isEqualTo(1L);
    }

    private void insertTransaction(UUID transactionId, UUID clientId, UUID accountId, String currency,
        String type, String amount) {
        jdbc.update("""
            INSERT INTO bank_transaction (transaction_id, source_system, bank_transaction_id, client_id, account_id,
                legal_entity_id, type, amount, currency, occurred_at, status, imported_at)
            VALUES (?, 'CORE-BANK', ?, ?, ?, ?, ?, ?, ?, NOW(), 'PENDING', NOW())
            """, transactionId, "BTX-" + transactionId, clientId, accountId, ENTITY, type, new BigDecimal(amount), currency);
    }

    private UUID persistClient() {
        UUID clientId = UUID.randomUUID();
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"), new PersonName("Tan"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("jane.tan." + UUID.randomUUID() + "@example.com"),
            new PhoneNumber(uniquePhone()),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        clients.saveAndFlush(Client.create(new ClientId(clientId), ENTITY, UUID.randomUUID().toString(), profile, Instant.now()));
        return clientId;
    }

    private static String uniquePhone() {
        long suffix = Math.abs(UUID.randomUUID().getLeastSignificantBits()) % 100_000_000L;
        return String.format("+65%08d", suffix);
    }

    private UUID persistAccount(UUID clientId, String currency) {
        Account account = new Account(UUID.randomUUID(), clientId, ENTITY, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), currency, "SG-01", Instant.now());
        return accounts.saveAndFlush(account).accountId();
    }
}

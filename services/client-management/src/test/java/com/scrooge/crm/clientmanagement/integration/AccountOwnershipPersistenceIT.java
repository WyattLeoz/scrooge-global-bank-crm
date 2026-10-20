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
 * Repository/persistence proof for the account ownership model. Docker-dependent: skipped when a
 * container runtime is unavailable and reported as pending, never as passed.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class AccountOwnershipPersistenceIT {

    private static final String ENTITY = "SG-TEST-ENTITY";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    private final ClientRepository clients;
    private final AccountRepository accounts;
    private final JdbcTemplate jdbc;

    @Autowired
    AccountOwnershipPersistenceIT(ClientRepository clients, AccountRepository accounts, JdbcTemplate jdbc) {
        this.clients = clients;
        this.accounts = accounts;
        this.jdbc = jdbc;
    }

    @Test
    void rejectsAccountForUnknownClient() {
        Account orphan = new Account(UUID.randomUUID(), UUID.randomUUID(), ENTITY, "Savings", "Active",
            LocalDate.parse("2026-09-12"), BigDecimal.ZERO, "SGD", "SG-01", Instant.now());

        assertThatThrownBy(() -> accounts.saveAndFlush(orphan)).isInstanceOf(DataAccessException.class);
    }

    @Test
    void optimisticLockingIncrementsRecordVersion() {
        UUID clientId = persistClient();
        Account account = accounts.saveAndFlush(account(clientId));
        assertThat(account.recordVersion()).isZero();

        account.delete(Instant.now());
        Account updated = accounts.saveAndFlush(account);

        assertThat(updated.recordVersion()).isGreaterThan(account.recordVersion());
        assertThat(accounts.findIncludingDeleted(account.accountId()))
            .get()
            .extracting(Account::recordVersion)
            .isEqualTo(updated.recordVersion());
    }

    @Test
    void hardDeletionIsRejectedByTrigger() {
        UUID clientId = persistClient();
        UUID accountId = accounts.saveAndFlush(account(clientId)).accountId();

        assertThatThrownBy(() -> jdbc.update("DELETE FROM bank_account WHERE account_id = ?", accountId))
            .isInstanceOf(DataAccessException.class);
    }

    @Test
    void associationIsImmutableAndSoftDeletedClientIsRetained() {
        UUID clientId = persistClient();
        UUID accountId = accounts.saveAndFlush(account(clientId)).accountId();

        assertThatThrownBy(() -> jdbc.update("UPDATE bank_account SET client_id = ? WHERE account_id = ?",
            UUID.randomUUID(), accountId)).isInstanceOf(DataAccessException.class);

        // Soft-deleting the client keeps both the client and account rows.
        jdbc.update("UPDATE client SET lifecycle = 'DELETED', deleted_at = NOW() WHERE client_id = ?", clientId);
        assertThat(accounts.findIncludingDeleted(accountId)).isPresent();
    }

    private UUID persistClient() {
        UUID clientId = UUID.randomUUID();
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"), new PersonName("Tan"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("jane.tan." + UUID.randomUUID() + "@example.com"),
            new PhoneNumber(uniquePhone()),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        Client client = Client.create(new ClientId(clientId), ENTITY, UUID.randomUUID().toString(), profile, Instant.now());
        clients.saveAndFlush(client);
        return clientId;
    }

    private static String uniquePhone() {
        long suffix = Math.abs(UUID.randomUUID().getLeastSignificantBits()) % 100_000_000L;
        return String.format("+65%08d", suffix);
    }

    private Account account(UUID clientId) {
        return new Account(UUID.randomUUID(), clientId, ENTITY, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), "SGD", "SG-01", Instant.now());
    }
}

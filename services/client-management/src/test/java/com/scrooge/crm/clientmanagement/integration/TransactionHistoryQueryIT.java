package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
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
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionFilter;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionHistorySpecification;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionSort;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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
 * Docker-backed proof that transaction read queries enforce deterministic ordering, filter
 * combinations, page boundaries, and retained history for a soft-deleted account. Executed when a
 * container runtime is available.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class TransactionHistoryQueryIT {

    private static final String ENTITY = "SG-TEST-ENTITY";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    private final ClientRepository clients;
    private final AccountRepository accounts;
    private final BankTransactionRepository transactions;
    private final JdbcTemplate jdbc;

    @Autowired
    TransactionHistoryQueryIT(
        ClientRepository clients,
        AccountRepository accounts,
        BankTransactionRepository transactions,
        JdbcTemplate jdbc
    ) {
        this.clients = clients;
        this.accounts = accounts;
        this.transactions = transactions;
        this.jdbc = jdbc;
    }

    @Test
    void ordersEqualOccurrenceInstantsDeterministicallyByTransactionId() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId);
        Instant occurredAt = Instant.parse("2026-09-18T09:30:00Z");
        BankTransaction first = persistTransaction(clientId, accountId, occurredAt, TransactionStatus.COMPLETED,
            TransactionType.DEPOSIT, "11.0000");
        BankTransaction second = persistTransaction(clientId, accountId, occurredAt, TransactionStatus.COMPLETED,
            TransactionType.DEPOSIT, "22.0000");
        BankTransaction third = persistTransaction(clientId, accountId, occurredAt, TransactionStatus.COMPLETED,
            TransactionType.DEPOSIT, "33.0000");

        List<UUID> descendingIds = transactions.findAll(
                TransactionHistorySpecification.forClient(clientId, ENTITY, TransactionFilter.none()),
                TransactionSort.parse("occurredAt,desc").toPageable(0, 50)).getContent().stream()
            .map(BankTransaction::transactionId).toList();
        List<UUID> ascendingIds = transactions.findAll(
                TransactionHistorySpecification.forClient(clientId, ENTITY, TransactionFilter.none()),
                TransactionSort.parse("occurredAt,asc").toPageable(0, 50)).getContent().stream()
            .map(BankTransaction::transactionId).toList();

        // Descending order is the exact reverse of ascending, and both are stable across repeats.
        assertThat(descendingIds).isEqualTo(ascendingIds.reversed());
        assertThat(descendingIds).containsExactlyInAnyOrder(first.transactionId(), second.transactionId(),
            third.transactionId());
        List<UUID> repeated = transactions.findAll(
                TransactionHistorySpecification.forClient(clientId, ENTITY, TransactionFilter.none()),
                TransactionSort.parse("occurredAt,desc").toPageable(0, 50)).getContent().stream()
            .map(BankTransaction::transactionId).toList();
        assertThat(repeated).isEqualTo(descendingIds);
    }

    @Test
    void appliesFilterCombinationsAndInclusiveBounds() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId);
        Instant inside = Instant.parse("2026-09-15T00:00:00Z");
        Instant outside = Instant.parse("2026-10-15T00:00:00Z");
        persistTransaction(clientId, accountId, inside, TransactionStatus.COMPLETED, TransactionType.DEPOSIT, "10.0000");
        persistTransaction(clientId, accountId, inside, TransactionStatus.PENDING, TransactionType.WITHDRAWAL, "20.0000");
        persistTransaction(clientId, accountId, outside, TransactionStatus.COMPLETED, TransactionType.DEPOSIT, "30.0000");

        assertThat(findClient(clientId, new TransactionFilter(TransactionStatus.COMPLETED, null, null, null))
            .getContent()).hasSize(2);
        assertThat(findClient(clientId, new TransactionFilter(null, TransactionType.WITHDRAWAL, null, null))
            .getContent()).hasSize(1);
        assertThat(findClient(clientId, new TransactionFilter(TransactionStatus.COMPLETED, TransactionType.DEPOSIT,
            null, null)).getContent()).hasSize(2);
        // Inclusive bounds: the transaction exactly on the boundary is returned.
        assertThat(findClient(clientId, new TransactionFilter(null, null, inside, inside)).getContent()).hasSize(2);
        assertThat(findClient(clientId, new TransactionFilter(null, null, inside, inside)).getTotalElements())
            .isEqualTo(2);
    }

    @Test
    void pageBoundariesPagePastTheEndAndTotalCountAreStable() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId);
        for (int index = 0; index < 5; index++) {
            persistTransaction(clientId, accountId, Instant.parse("2026-09-18T09:30:00Z").plusSeconds(index),
                TransactionStatus.COMPLETED, TransactionType.DEPOSIT, "1" + index + ".0000");
        }

        var firstPage = transactions.findAll(
            TransactionHistorySpecification.forClient(clientId, ENTITY, TransactionFilter.none()),
            TransactionSort.defaultSort().toPageable(0, 2));
        var secondPage = transactions.findAll(
            TransactionHistorySpecification.forClient(clientId, ENTITY, TransactionFilter.none()),
            TransactionSort.defaultSort().toPageable(1, 2));
        var pastEnd = transactions.findAll(
            TransactionHistorySpecification.forClient(clientId, ENTITY, TransactionFilter.none()),
            TransactionSort.defaultSort().toPageable(10, 2));

        assertThat(firstPage.getContent()).hasSize(2);
        assertThat(firstPage.getTotalElements()).isEqualTo(5);
        assertThat(firstPage.getTotalPages()).isEqualTo(3);
        assertThat(firstPage.hasNext()).isTrue();
        assertThat(secondPage.getContent()).hasSize(2);
        assertThat(pastEnd.getContent()).isEmpty();
        assertThat(pastEnd.getTotalElements()).isEqualTo(5);
    }

    @Test
    void softDeletedAccountRetainsReadableHistory() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId);
        persistTransaction(clientId, accountId, Instant.parse("2026-09-18T09:30:00Z"), TransactionStatus.COMPLETED,
            TransactionType.DEPOSIT, "40.0000");
        jdbc.update("UPDATE bank_account SET deleted_at = created_at + INTERVAL '1 second' WHERE account_id = ?", accountId);

        assertThat(transactions.findAll(
            TransactionHistorySpecification.forAccount(accountId, clientId, ENTITY, TransactionFilter.none()),
            TransactionSort.defaultSort().toPageable(0, 50)).getContent()).hasSize(1);
    }

    @Test
    void transactionIdFilterNarrowsACollectionToASingleRow() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId);
        BankTransaction first = persistTransaction(clientId, accountId, Instant.parse("2026-09-18T09:30:00Z"),
            TransactionStatus.COMPLETED, TransactionType.DEPOSIT, "10.0000");
        persistTransaction(clientId, accountId, Instant.parse("2026-09-18T09:31:00Z"),
            TransactionStatus.COMPLETED, TransactionType.DEPOSIT, "20.0000");

        var filtered = findClient(clientId, new TransactionFilter(null, null, null, null, first.transactionId()));

        assertThat(filtered.getContent()).singleElement()
            .extracting(BankTransaction::transactionId).isEqualTo(first.transactionId());
        assertThat(filtered.getTotalElements()).isEqualTo(1);
    }

    private org.springframework.data.domain.Page<BankTransaction> findClient(UUID clientId, TransactionFilter filter) {
        return transactions.findAll(
            TransactionHistorySpecification.forClient(clientId, ENTITY, filter),
            TransactionSort.defaultSort().toPageable(0, 50));
    }

    private BankTransaction persistTransaction(UUID clientId, UUID accountId, Instant occurredAt,
        TransactionStatus status, TransactionType type, String amount) {
        return transactions.saveAndFlush(BankTransaction.create("CORE_BANKING_SIMULATOR",
            "BTX-" + UUID.randomUUID(), clientId, accountId, ENTITY, type, new BigDecimal(amount), "SGD",
            occurredAt, status, occurredAt.plusSeconds(30), occurredAt.plusSeconds(60)));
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

    private UUID persistAccount(UUID clientId) {
        Account account = new Account(UUID.randomUUID(), clientId, ENTITY, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), "SGD", "SG-01", Instant.now());
        return accounts.saveAndFlush(account).accountId();
    }

    private static String uniquePhone() {
        long suffix = Math.abs(UUID.randomUUID().getLeastSignificantBits()) % 100_000_000L;
        return String.format("+65%08d", suffix);
    }
}

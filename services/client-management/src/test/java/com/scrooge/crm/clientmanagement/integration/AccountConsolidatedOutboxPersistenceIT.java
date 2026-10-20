package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.account.AccountCreationStore;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationDeliveryState;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationEventType;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.account.CreateAccountCommand;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AccountNotificationMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Application-level, Docker-backed proof that an account mutation and its consolidated audit and
 * notification intents commit in one transaction, that a failure rolls all intent back, and that
 * mapping account notifications onto the existing email outbox does not duplicate delivery. Docker-
 * dependent.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class AccountConsolidatedOutboxPersistenceIT {

    private static final String ENTITY = "SG-TEST-ENTITY";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    private final ClientRepository clients;
    private final AccountRepository accounts;
    private final AccountCreationStore creationStore;
    private final AccountAuditOutboxRepository accountAudits;
    private final AccountNotificationOutboxRepository accountNotifications;
    private final AccountNotificationMapper mapper;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    @Autowired
    AccountConsolidatedOutboxPersistenceIT(
        ClientRepository clients,
        AccountRepository accounts,
        AccountCreationStore creationStore,
        AccountAuditOutboxRepository accountAudits,
        AccountNotificationOutboxRepository accountNotifications,
        AccountNotificationMapper mapper,
        JdbcTemplate jdbc,
        TransactionTemplate transactions
    ) {
        this.clients = clients;
        this.accounts = accounts;
        this.creationStore = creationStore;
        this.accountAudits = accountAudits;
        this.accountNotifications = accountNotifications;
        this.mapper = mapper;
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    @Test
    void accountMutationCommitsAuditAndNotificationIntentAtomicallyAndMapsWithoutDuplication() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = persistClient(agentId);
        UUID reservationId = UUID.randomUUID();
        Actor actor = actor(agentId);

        transactions.executeWithoutResult(status ->
            creationStore.persist(command(clientId), actor, "corr-atomic", "op-atomic", reservationId));

        assertThat(count("bank_account")).isEqualTo(1);
        assertThat(count("account_audit_outbox")).isEqualTo(1);
        assertThat(count("account_notification_outbox")).isEqualTo(1);
        UUID accountId = accounts.findByClientIdAndDeletedAtIsNull(clientId,
            org.springframework.data.domain.PageRequest.of(0, 10)).getContent().getFirst().accountId();
        assertThat(accountAudits.findByAccountIdOrderByOccurredAtAsc(accountId))
            .singleElement()
            .satisfies(event -> assertThat(event.action()).isEqualTo("ACCOUNT_CREATED"));

        // Map the account notification intent onto the existing email outbox.
        int mapped = mapper.mapPendingAccountNotifications();
        assertThat(mapped).isEqualTo(1);
        assertThat(count("email_event")).isEqualTo(1);
        assertThat(count("email_recipient")).isEqualTo(1);
        assertThat(count("email_outbox")).isEqualTo(1);

        // Re-running does not duplicate delivery: the intent is already DELIVERED and skipped.
        assertThat(mapper.mapPendingAccountNotifications()).isZero();
        assertThat(count("email_event")).isEqualTo(1);
        assertThat(count("email_outbox")).isEqualTo(1);
    }

    @Test
    void failedAccountMutationRollsBackAccountAuditAndNotificationIntentTogether() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = persistClient(agentId);
        Actor actor = actor(agentId);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            creationStore.persist(command(clientId), actor, "corr-rollback", "op-rollback", UUID.randomUUID());
            throw new IllegalStateException("synthetic persistence failure after intent");
        })).isInstanceOf(IllegalStateException.class);

        // Scoped to this test's client: the account and both intent rows rolled back together.
        assertThat(countByClient("bank_account", clientId)).isZero();
        assertThat(countByClient("account_audit_outbox", clientId)).isZero();
        assertThat(countByClient("account_notification_outbox", clientId)).isZero();
    }

    @Test
    void notificationSelectionHonoursAvailabilityAndAttemptBatchLimit() {
        Instant now = Instant.parse("2026-10-09T00:00:00Z");
        AccountNotificationOutbox first = new AccountNotificationOutbox(
            AccountNotificationEventType.ACCOUNT_CREATED, UUID.randomUUID(), UUID.randomUUID(),
            "op-eligible-1", "corr-eligible-1", now.minusSeconds(2));
        AccountNotificationOutbox second = new AccountNotificationOutbox(
            AccountNotificationEventType.ACCOUNT_CREATED, UUID.randomUUID(), UUID.randomUUID(),
            "op-eligible-2", "corr-eligible-2", now.minusSeconds(1));
        AccountNotificationOutbox delayed = new AccountNotificationOutbox(
            AccountNotificationEventType.ACCOUNT_DELETED, UUID.randomUUID(), UUID.randomUUID(),
            "op-delayed", "corr-delayed", now.minusSeconds(3));
        delayed.retry(now.plusSeconds(30));
        accountNotifications.saveAllAndFlush(java.util.List.of(first, second, delayed));

        var selected = accountNotifications
            .findByDeliveryStateAndAvailableAtLessThanEqualOrderByOccurredAtAsc(
                AccountNotificationDeliveryState.PENDING, now, PageRequest.of(0, 1));

        assertThat(selected)
            .extracting(AccountNotificationOutbox::eventId)
            .containsExactly(first.eventId())
            .doesNotContain(second.eventId(), delayed.eventId());
    }

    private long count(String table) {
        Long value = jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return value == null ? 0 : value;
    }

    private long countByClient(String table, UUID clientId) {
        Long value = jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE client_id = ?", Long.class, clientId);
        return value == null ? 0 : value;
    }

    private CreateAccountCommand command(UUID clientId) {
        return new CreateAccountCommand(clientId, "Savings", "Active", LocalDate.parse("2026-09-12"),
            new BigDecimal("1250.5000"), "SGD", "SG-CBD-01");
    }

    private static Actor actor(UUID agentId) {
        return new Actor("subject", "jti", Instant.now(), "client-id",
            Set.of("accounts.write"), agentId, ENTITY);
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

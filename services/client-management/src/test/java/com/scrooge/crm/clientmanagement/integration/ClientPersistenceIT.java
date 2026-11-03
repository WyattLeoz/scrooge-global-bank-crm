package com.scrooge.crm.clientmanagement.integration;

import com.scrooge.crm.clientmanagement.support.TestClients;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.client.SingaporeRegionPolicy;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
@ExtendWith(OutputCaptureExtension.class)
class ClientPersistenceIT {

    private final ClientRepository clients;
    private final JdbcTemplate jdbc;

    @Autowired
    ClientPersistenceIT(ClientRepository clients, JdbcTemplate jdbc) {
        this.clients = clients;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void clearDatabase() {
        clients.deleteAll();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            value = com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction.class,
            names = {"RECORD_OUTREACH", "READ_OUTREACH_HISTORY"})
    void outreachDecisionTracksPersistedOwnershipEntityReassignmentAndDeletion(
            com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction action) {
        Client saved = clients.saveAndFlush(client("entity-sg", "agent-1", "outreach@example.com", "+6581234567"));
        var decisions = new com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecisionService(
                clients, java.time.Clock.systemUTC());
        UUID id = saved.clientId().value();
        assertThat(decisions.decide(id, "agent-1", "entity-sg", action).allowed()).isTrue();
        assertThat(decisions.decide(id, "agent-2", "entity-sg", action).allowed()).isFalse();
        assertThat(decisions.decide(id, "agent-1", "entity-hk", action).allowed()).isFalse();
        jdbc.update("UPDATE client SET owning_agent_id = 'agent-2' WHERE record_id = ?", saved.recordId());
        assertThat(decisions.decide(id, "agent-1", "entity-sg", action).allowed()).isFalse();
        assertThat(decisions.decide(id, "agent-2", "entity-sg", action).allowed()).isTrue();
        jdbc.update("UPDATE client SET lifecycle = 'DELETED', deleted_at = now() WHERE record_id = ?", saved.recordId());
        assertThat(decisions.decide(id, "agent-2", "entity-sg", action).allowed()).isFalse();
    }

    @Test
    void migrationAndJpaMappingPersistAClient() {
        Client saved = clients.saveAndFlush(client("entity-sg", "agent-1", "person@example.com", "+6581234567"));

        assertThat(saved.recordId()).isNotNull();
        assertThat(saved.lifecycle()).isEqualTo(ClientLifecycle.INACTIVE);
        assertThat(saved.recordVersion()).isZero();
    }

    @Test
    void databaseRejectsRequiredAndCheckConstraintViolations() {
        Client saved = clients.saveAndFlush(client(
            "entity-sg", "agent-1", "person@example.com", "+6581234567"
        ));

        assertThatThrownBy(() -> jdbc.update(
            "UPDATE client SET first_name = NULL WHERE record_id = ?",
            saved.recordId()
        )).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
            "UPDATE client SET lifecycle = 'ACTIVE' WHERE record_id = ?",
            saved.recordId()
        )).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
            "UPDATE client SET postal_code = 'ABC123' WHERE record_id = ?",
            saved.recordId()
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void normalizedEmailAndPhoneAreUniqueInsideALegalEntity(CapturedOutput output) {
        clients.saveAndFlush(client("entity-sg", "agent-1", "person@example.com", "+6581234567"));

        assertThatThrownBy(() -> clients.saveAndFlush(
            client("entity-sg", "agent-2", "person@example.com", "+6581234567")
        )).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(output).doesNotContain("person@example.com", "+6581234567");
    }

    @Test
    void sameContactKeysCanExistInIsolatedLegalEntities() {
        clients.saveAndFlush(client("entity-sg", "agent-1", "person@example.com", "+6581234567"));
        clients.saveAndFlush(client("entity-hk", "agent-2", "person@example.com", "+6581234567"));

        assertThat(clients.count()).isEqualTo(2);
    }

    @Test
    void sameClientIdCanExistInIsolatedLegalEntities() {
        ClientId sharedId = ClientId.generate();
        clients.saveAndFlush(client(sharedId, "entity-sg", "agent-1", "one@example.com", "+6581234567"));
        clients.saveAndFlush(client(sharedId, "entity-hk", "agent-2", "two@example.com", "+6587654321"));

        assertThat(clients.count()).isEqualTo(2);
    }

    @Test
    void concurrentDuplicateEmailAllowsOnlyOneCommit(CapturedOutput output) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Boolean> first = executor.submit(() -> saveAfter(start, "+6581234567"));
            Future<Boolean> second = executor.submit(() -> saveAfter(start, "+6587654321"));
            start.countDown();

            assertThat(first.get() ^ second.get()).isTrue();
            assertThat(clients.count()).isEqualTo(1);
            assertThat(output).doesNotContain("same@example.com");
        }
    }

    @Test
    void ordinaryLookupExcludesDeletedLifecycle() {
        Client saved = clients.saveAndFlush(client("entity-sg", "agent-1", "person@example.com", "+6581234567"));

        assertThat(clients.findByLegalEntityIdAndClientIdAndLifecycleNot(
            "entity-sg",
            saved.clientId().value(),
            ClientLifecycle.DELETED
        )).isPresent();
        assertThat(clients.findByLegalEntityIdAndClientIdAndLifecycleNot(
            "entity-hk",
            saved.clientId().value(),
            ClientLifecycle.DELETED
        )).isEmpty();
    }

    @Test
    void staleRecordVersionCannotOverwriteAConcurrentChange() {
        Client stale = clients.saveAndFlush(client(
            "entity-sg", "agent-1", "person@example.com", "+6581234567"
        ));
        jdbc.update(
            "UPDATE client SET record_version = record_version + 1, updated_at = updated_at + INTERVAL '1 second' WHERE record_id = ?",
            stale.recordId()
        );

        assertThatThrownBy(() -> clients.saveAndFlush(stale))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    private boolean saveAfter(CountDownLatch start, String phone) throws InterruptedException {
        start.await();
        try {
            clients.saveAndFlush(client("entity-sg", UUID.randomUUID().toString(), "same@example.com", phone));
            return true;
        } catch (DataIntegrityViolationException exception) {
            return false;
        }
    }

    private Client client(String entity, String agent, String email, String phone) {
        return client(ClientId.generate(), entity, agent, email, phone);
    }

    private Client client(ClientId clientId, String entity, String agent, String email, String phone) {
        PostalAddress postalAddress = new SingaporeRegionPolicy("Singapore", "Singapore").validate(new PostalAddress(
            "1 Marina Boulevard",
            "Singapore",
            "Singapore",
            "Singapore",
            "018989"
        ));
        ClientProfile profile = new ClientProfile(
            PersonName.of("Jane", "firstName"),
            PersonName.of("Tan", "lastName"),
            LocalDate.of(1990, 1, 1),
            Gender.FEMALE,
            new EmailAddress(email),
            new PhoneNumber(phone),
            postalAddress
        );
        return TestClients.create(clientId, entity, agent, profile, Instant.parse("2026-09-15T00:00:00Z"));
    }
}

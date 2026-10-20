package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.CoreBankingImportService;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Real HTTP/OAuth process and PostgreSQL proof of the synthetic source-to-import path. */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class SyntheticSimulatorImportIT {

    private static final UUID CLIENT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID ACCOUNT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final String ENTITY = "SG-TEST-ENTITY";
    private static Process simulator;

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    @DynamicPropertySource
    static void simulatorProperties(DynamicPropertyRegistry registry) throws IOException {
        ProcessBuilder builder = new ProcessBuilder("python3", "-u", "simulator/server.py");
        builder.environment().put("DEMO_CORE_BANKING_CLIENT_ID", "demo-client");
        builder.environment().put("DEMO_CORE_BANKING_CLIENT_SECRET", "demo-secret");
        builder.environment().put("DEMO_CORE_BANKING_PORT", "0");
        builder.redirectErrorStream(true);
        simulator = builder.start();
        String announcement = new BufferedReader(new InputStreamReader(simulator.getInputStream())).readLine();
        if (announcement == null || !announcement.startsWith("Synthetic core-banking source listening on ")) {
            throw new IllegalStateException("Synthetic simulator did not start");
        }
        String baseUrl = announcement.substring(announcement.indexOf("http://"));
        registry.add("crm.core-banking.base-url", () -> baseUrl);
        registry.add("crm.core-banking.page-size", () -> "1");
        registry.add("spring.security.oauth2.client.registration.core-banking-changes.client-id", () -> "demo-client");
        registry.add("spring.security.oauth2.client.registration.core-banking-changes.client-secret", () -> "demo-secret");
        registry.add("spring.security.oauth2.client.provider.core-banking.token-uri", () -> baseUrl + "/oauth/token");
    }

    @AfterAll
    static void stopSimulator() throws InterruptedException {
        if (simulator != null) {
            simulator.destroy();
            if (!simulator.waitFor(5, TimeUnit.SECONDS)) {
                simulator.destroyForcibly();
            }
        }
    }

    @Autowired ClientRepository clients;
    @Autowired AccountRepository accounts;
    @Autowired CoreBankingImportService importer;
    @Autowired JdbcTemplate jdbc;

    @Test
    void importsNewUpdatedAndRejectedChangesThenSafelyReplays() {
        ClientProfile profile = new ClientProfile(
            new PersonName("Demo"), new PersonName("Customer"), LocalDate.of(1990, 1, 15),
            Gender.FEMALE, new EmailAddress("simulator@example.com"), new PhoneNumber("+6591234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        clients.saveAndFlush(Client.create(new ClientId(CLIENT_ID), ENTITY, UUID.randomUUID().toString(),
            profile, Instant.now()));
        accounts.saveAndFlush(new Account(ACCOUNT_ID, CLIENT_ID, ENTITY, "Savings", "Active",
            LocalDate.of(2026, 9, 12), new BigDecimal("10.0000"), "SGD", "SG-01", Instant.now()));

        var first = importer.importChanges();
        assertThat(first.status()).isEqualTo(ImportRunStatus.PARTIALLY_SUCCESSFUL);
        assertThat(first.processed()).isEqualTo(4);
        assertThat(first.accepted()).isEqualTo(3);
        assertThat(first.rejected()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bank_transaction", Long.class)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT status FROM bank_transaction WHERE bank_transaction_id = 'DEMO-BTX-1'",
            String.class)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT reason_code FROM import_rejection WHERE source_record_key = 'DEMO-BTX-INVALID'",
            String.class)).isEqualTo("INVALID_ENUM_VALUE");
        assertThat(jdbc.queryForObject("SELECT redacted_payload FROM import_rejection WHERE source_record_key = 'DEMO-BTX-INVALID'",
            String.class)).isNull();

        var replay = importer.importChanges();
        assertThat(replay.status()).isEqualTo(ImportRunStatus.PARTIALLY_SUCCESSFUL);
        assertThat(replay.accepted()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bank_transaction", Long.class)).isEqualTo(2L);
    }
}

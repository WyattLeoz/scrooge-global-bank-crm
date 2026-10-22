package com.scrooge.crm.clientmanagement.integration;

import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.seedSource;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.ClientManagementApplication;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Boots the documented maintenance profile against real source and target databases. */
@Testcontainers(disabledWithoutDocker = true)
class AccountMigrationCommandProfileIT {

    static ScratchDatabase target;

    static ScratchDatabase source;

    static String readonlyUrl;

    @BeforeAll
    static void seedEmptySource() throws Exception {
        source = ScratchDatabase.create("account_source");
        target = ScratchDatabase.create("client_management_target");
        readonlyUrl = seedSource(source);
        try (Connection admin = DriverManager.getConnection(
                source.url(), source.username(), source.password());
             Statement statement = admin.createStatement()) {
            statement.execute("TRUNCATE reservation_commit_outbox, audit_outbox, bank_account");
        }
    }

    @Test
    void documentedProfileBootsHeadlessRunsTheCommandAndReturnsWithAClosedContext() {
        SpringApplication application = new SpringApplication(ClientManagementApplication.class);
        ConfigurableApplicationContext context = application.run(
            "--spring.profiles.active=test,account-migration",
            "--spring.datasource.url=" + target.url(),
            "--spring.datasource.username=" + target.username(),
            "--spring.datasource.password=" + target.password(),
            "--crm.account-migration.source-url=" + readonlyUrl,
            "--crm.account-migration.source-username=crm_account_migration_reader",
            "--crm.account-migration.source-password=readonly"
        );

        assertThat(context.isActive()).isFalse();
    }
}

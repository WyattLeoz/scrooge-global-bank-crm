package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

class AccountMigrationProfileTest {

    private final YamlPropertySourceLoader loader = new YamlPropertySourceLoader();

    @Test
    void selectsTheHeadlessCommandAndDisablesEveryScheduler() throws IOException {
        assertThat(property("spring.main.web-application-type")).hasToString("none");
        assertThat(property("crm.maintenance.command")).isEqualTo("migrate-account-ownership");
        assertThat(property("crm.client.import.enabled")).isEqualTo(false);
        assertThat(property("crm.client.audit.dispatcher.enabled")).isEqualTo(false);
        assertThat(property("crm.client.account-audit.dispatcher.enabled")).isEqualTo(false);
        assertThat(property("crm.client.transaction-read-audit.dispatcher.enabled")).isEqualTo(false);
        assertThat(property("crm.client.import-audit.dispatcher.enabled")).isEqualTo(false);
        assertThat(property("crm.client.account-notification.dispatcher.enabled")).isEqualTo(false);
        assertThat(property("crm.email.dispatcher.enabled")).isEqualTo(false);
        assertThat(property("crm.client.business-events.dispatcher-enabled")).isEqualTo(false);
        assertThat(property("crm.client.import-retention.enabled")).isEqualTo(false);
    }

    private Object property(String name) throws IOException {
        return loader.load("application-account-migration.yml",
            new ClassPathResource("application-account-migration.yml")).getFirst().getProperty(name);
    }
}

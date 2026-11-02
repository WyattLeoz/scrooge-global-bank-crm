package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

/**
 * Proves the {@code importer} Spring profile is a headless, single-purpose worker profile:
 *
 * <ul>
 *   <li>the in-process import trigger stays disabled, because EventBridge Scheduler owns the trigger
 *       for the Lambda;</li>
 *   <li>Flyway is disabled, because schema migration is a one-shot ECS migration responsibility;</li>
 *   <li>the outbox delivery and retention schedulers stay disabled, because the continuously running
 *       Client Management ECS service owns them.</li>
 * </ul>
 */
class ImporterProfileTest {

    private final YamlPropertySourceLoader loader = new YamlPropertySourceLoader();

    @Test
    void inProcessImportTriggerStaysDisabled() throws IOException {
        assertThat(property("crm.client.import.enabled")).isEqualTo(false);
    }

    @Test
    void flywayIsDisabledInTheLambdaProcess() throws IOException {
        assertThat(property("spring.flyway.enabled")).isEqualTo(false);
    }

    @Test
    void outboxAndRetentionSchedulersAreDisabled() throws IOException {
        assertThat(property("crm.client.audit.dispatcher.enabled")).isEqualTo(false);
        assertThat(property("crm.client.account-audit.dispatcher.enabled")).isEqualTo(false);
        assertThat(property("crm.client.transaction-read-audit.dispatcher.enabled")).isEqualTo(false);
        assertThat(property("crm.client.import-audit.dispatcher.enabled")).isEqualTo(false);
        assertThat(property("crm.client.account-notification.dispatcher.enabled")).isEqualTo(false);
        assertThat(property("crm.email.dispatcher.enabled")).isEqualTo(false);
        assertThat(property("crm.client.business-events.dispatcher-enabled")).isEqualTo(false);
        assertThat(property("crm.client.import-retention.enabled")).isEqualTo(false);
    }

    @Test
    void theWebServerIsDisabledBecauseTheHandlerOwnsTheProcess() throws IOException {
        assertThat(property("spring.main.web-application-type")).hasToString("none");
    }

    @Test
    void declaresOnlyTheCoreBankingOAuthRegistration() throws IOException {
        assertThat(property("spring.security.oauth2.client.registration.core-banking-changes.provider"))
            .isEqualTo("core-banking");
        assertThat(property("spring.security.oauth2.client.provider.core-banking.token-uri"))
            // Only the api source registers this client; the default lets a files-mode task start without it.
            .isEqualTo("${CRM_CORE_BANKING_TOKEN_URI:http://127.0.0.1:1/oauth/token}");
        assertThat(property("spring.security.oauth2.client.registration.user-management.client-id"))
            .isNull();
    }

    private Object property(String name) throws IOException {
        return loader.load("application-importer.yml", new ClassPathResource("application-importer.yml"))
            .getFirst()
            .getProperty(name);
    }
}

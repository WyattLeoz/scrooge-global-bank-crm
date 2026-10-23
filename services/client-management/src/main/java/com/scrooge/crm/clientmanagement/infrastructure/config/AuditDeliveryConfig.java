package com.scrooge.crm.clientmanagement.infrastructure.config;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.audit.AuditDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AuditDeliveryDispatcher;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AuditDeliveryScheduler;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The account, import and transaction-read audit outboxes: one dispatcher each, delivering
 * independently of the others, and one scheduler each behind its own enabled flag. Table, settings
 * prefix and metric names stay per outbox.
 */
@Configuration
public class AuditDeliveryConfig {

    @Bean
    AuditDeliveryDispatcher<AccountAuditOutbox> accountAuditOutboxDispatcher(
        AccountAuditOutboxRepository outbox,
        AuditDeliveryPort<AccountAuditOutbox> delivery,
        Environment environment,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        return new AuditDeliveryDispatcher<>("account audit", "crm.account.audit.dispatch", outbox, delivery,
            AuditDispatchSettings.bind(environment, "crm.client.account-audit.dispatcher", "Account audit"),
            event -> "Action: " + event.action() + ", Account: " + event.accountId(), clock, meterRegistry);
    }

    @Bean
    AuditDeliveryDispatcher<ImportAuditOutbox> importAuditOutboxDispatcher(
        ImportAuditOutboxRepository outbox,
        AuditDeliveryPort<ImportAuditOutbox> delivery,
        Environment environment,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        return new AuditDeliveryDispatcher<>("import audit", "crm.import.audit.dispatch", outbox, delivery,
            AuditDispatchSettings.bind(environment, "crm.client.import-audit.dispatcher", "Import audit"),
            event -> "Action: " + event.action(), clock, meterRegistry);
    }

    @Bean
    AuditDeliveryDispatcher<TransactionReadAuditOutbox> transactionReadAuditOutboxDispatcher(
        TransactionReadAuditOutboxRepository outbox,
        AuditDeliveryPort<TransactionReadAuditOutbox> delivery,
        Environment environment,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        return new AuditDeliveryDispatcher<>("transaction read audit", "crm.transaction.read-audit.dispatch",
            outbox, delivery,
            AuditDispatchSettings.bind(environment, "crm.client.transaction-read-audit.dispatcher",
                "Transaction read audit"),
            event -> "Action: " + event.action(), clock, meterRegistry);
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "crm.client.account-audit.dispatcher.enabled", havingValue = "true", matchIfMissing = true)
    static class AccountAuditScheduling {

        @Bean
        AuditDeliveryScheduler accountAuditOutboxScheduler(
            AuditDeliveryDispatcher<AccountAuditOutbox> dispatcher,
            @Value("${crm.client.account-audit.dispatcher.interval-ms:5000}") String interval
        ) {
            return new AuditDeliveryScheduler("Account audit", dispatcher, millis(interval));
        }
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "crm.client.import-audit.dispatcher.enabled", havingValue = "true", matchIfMissing = true)
    static class ImportAuditScheduling {

        @Bean
        AuditDeliveryScheduler importAuditOutboxScheduler(
            AuditDeliveryDispatcher<ImportAuditOutbox> dispatcher,
            @Value("${crm.client.import-audit.dispatcher.interval-ms:5000}") String interval
        ) {
            return new AuditDeliveryScheduler("Import audit", dispatcher, millis(interval));
        }
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(
        name = "crm.client.transaction-read-audit.dispatcher.enabled",
        havingValue = "true",
        matchIfMissing = true
    )
    static class TransactionReadAuditScheduling {

        @Bean
        AuditDeliveryScheduler transactionReadAuditOutboxScheduler(
            AuditDeliveryDispatcher<TransactionReadAuditOutbox> dispatcher,
            @Value("${crm.client.transaction-read-audit.dispatcher.interval-ms:5000}") String interval
        ) {
            return new AuditDeliveryScheduler("Transaction read audit", dispatcher, millis(interval));
        }
    }

    private static Duration millis(String interval) {
        return DurationStyle.detectAndParse(interval, ChronoUnit.MILLIS);
    }
}

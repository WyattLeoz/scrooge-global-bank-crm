package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.audit.AuditDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AuditDeliveryScheduler;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.FixedDelayTask;

/**
 * The account, import and transaction-read audit outboxes keep their own settings prefix, enabled
 * flag, interval and metric names.
 */
class AuditDeliveryConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(Collaborators.class, AuditDeliveryConfig.class)
        .withPropertyValues(
            "crm.client.account-audit.dispatcher.legal-entity-id=SG-TEST-ENTITY",
            "crm.client.import-audit.dispatcher.legal-entity-id=SG-TEST-ENTITY",
            "crm.client.transaction-read-audit.dispatcher.legal-entity-id=SG-TEST-ENTITY");

    @Test
    void schedulesEveryOutboxByDefaultWithItsOwnIntervalAndMetrics() {
        runner.withPropertyValues("crm.client.import-audit.dispatcher.interval-ms=7000").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(AuditDeliveryScheduler.class)).containsOnlyKeys(
                "accountAuditOutboxScheduler", "importAuditOutboxScheduler", "transactionReadAuditOutboxScheduler");
            assertThat(context.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks())
                .extracting(scheduled -> ((FixedDelayTask) scheduled.getTask()).getIntervalDuration())
                .containsExactlyInAnyOrder(Duration.ofMillis(5000), Duration.ofMillis(7000), Duration.ofMillis(5000));
            MeterRegistry meters = context.getBean(MeterRegistry.class);
            for (String prefix : new String[] {
                "crm.account.audit.dispatch", "crm.import.audit.dispatch", "crm.transaction.read-audit.dispatch"
            }) {
                for (String outcome : new String[] {"success", "failure", "redrive"}) {
                    assertThat(meters.find(prefix + "." + outcome).counter()).as(prefix + "." + outcome).isNotNull();
                }
            }
        });
    }

    @Test
    void eachEnabledFlagTurnsOffOnlyItsOwnScheduler() {
        runner.withPropertyValues(
            "crm.client.account-audit.dispatcher.enabled=false",
            "crm.client.transaction-read-audit.dispatcher.enabled=false"
        ).run(context -> assertThat(context.getBeansOfType(AuditDeliveryScheduler.class))
            .containsOnlyKeys("importAuditOutboxScheduler"));
    }

    @Test
    void refusesToStartWithoutTheDeploymentLegalEntity() {
        new ApplicationContextRunner()
            .withUserConfiguration(Collaborators.class, AuditDeliveryConfig.class)
            .withPropertyValues(
                "crm.client.account-audit.dispatcher.legal-entity-id=SG-TEST-ENTITY",
                "crm.client.import-audit.dispatcher.legal-entity-id=SG-TEST-ENTITY")
            .run(context -> assertThat(context).getFailure()
                .rootCause().hasMessage("Transaction read audit dispatcher legal entity ID is required"));
    }

    @Configuration(proxyBeanMethods = false)
    @SuppressWarnings("unchecked")
    static class Collaborators {

        @Bean
        AccountAuditOutboxRepository accountAuditOutboxRepository() {
            return mock(AccountAuditOutboxRepository.class);
        }

        @Bean
        ImportAuditOutboxRepository importAuditOutboxRepository() {
            return mock(ImportAuditOutboxRepository.class);
        }

        @Bean
        TransactionReadAuditOutboxRepository transactionReadAuditOutboxRepository() {
            return mock(TransactionReadAuditOutboxRepository.class);
        }

        @Bean
        AuditDeliveryPort<AccountAuditOutbox> accountAuditDelivery() {
            return mock(AuditDeliveryPort.class);
        }

        @Bean
        AuditDeliveryPort<ImportAuditOutbox> importAuditDelivery() {
            return mock(AuditDeliveryPort.class);
        }

        @Bean
        AuditDeliveryPort<TransactionReadAuditOutbox> transactionReadAuditDelivery() {
            return mock(AuditDeliveryPort.class);
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }
}

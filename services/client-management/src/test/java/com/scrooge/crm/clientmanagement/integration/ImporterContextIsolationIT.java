package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionImportService;
import com.scrooge.crm.clientmanagement.infrastructure.bankfiles.BankFileImportService;
import com.scrooge.crm.clientmanagement.infrastructure.config.CoreBankingProperties;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.CoreBankingImportService;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.TransactionImportRunner;
import com.scrooge.crm.importer.ImporterOAuthConfig;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AccountNotificationOutboxScheduler;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AuditDeliveryScheduler;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AuditOutboxScheduler;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.BusinessEventOutboxScheduler;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.CoreBankingImportScheduler;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.EmailOutboxScheduler;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.ImportRetentionScheduler;
import com.scrooge.crm.importer.CoreBankingImportApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Docker-backed proof that booting the headless {@link CoreBankingImportApplication} with the
 * {@code importer} profile provides the import path but starts
 * <strong>none</strong> of the ECS-owned schedulers. This is the seam that keeps the Lambda from
 * duplicating outbox delivery, retention, or the in-process import trigger.
 */
// The importer profile disables Flyway for the Lambda; the test re-enables it so the Testcontainers
// database has the Client Management schema. The Flyway-off guarantee is asserted by
// ImporterProfileTest directly against the profile YAML.
@SpringBootTest(classes = CoreBankingImportApplication.class,
    properties = "spring.flyway.enabled=true")
@ActiveProfiles({"test", "importer"})
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class ImporterContextIsolationIT {

    @Autowired
    private ApplicationContext context;

    @Test
    void providesTheImportServiceAndCoreBeans() {
        assertThat(context.getBean(TransactionImportRunner.class)).isInstanceOf(BankFileImportService.class);
        assertThat(context.getBean(ImportPageProcessor.class)).isNotNull();
        assertThat(context.getBean(TransactionImportService.class)).isNotNull();
    }

    @Test
    void readsBankFilesWithoutTheCoreBankingConnection() {
        // The default source is files, so the task starts with no CRM_CORE_BANKING_* settings and no
        // OAuth client registration.
        for (Class<?> httpSource : new Class<?>[] {
            CoreBankingImportService.class, CoreBankingProperties.class, ImporterOAuthConfig.class
        }) {
            assertThat(context.getBeanNamesForType(httpSource))
                .as("%s belongs to the HTTP source only", httpSource.getSimpleName())
                .isEmpty();
        }
    }

    @Test
    void startsNoSchedulerComponent() {
        for (Class<?> scheduler : new Class<?>[] {
            CoreBankingImportScheduler.class,
            AuditOutboxScheduler.class,
            AuditDeliveryScheduler.class,
            AccountNotificationOutboxScheduler.class,
            EmailOutboxScheduler.class,
            BusinessEventOutboxScheduler.class,
            ImportRetentionScheduler.class
        }) {
            assertThat(context.getBeanNamesForType(scheduler))
                .as("forbidden scheduler %s must not be started in the importer context", scheduler.getSimpleName())
                .isEmpty();
        }
    }
}

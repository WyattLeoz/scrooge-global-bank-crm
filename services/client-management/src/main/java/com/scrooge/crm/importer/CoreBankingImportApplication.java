package com.scrooge.crm.importer;

import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunLifecycleService;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionImportService;
import com.scrooge.crm.clientmanagement.infrastructure.cache.TransactionPageCacheConfig;
import com.scrooge.crm.clientmanagement.infrastructure.bankfiles.BankFileImportService;
import com.scrooge.crm.clientmanagement.infrastructure.bankfiles.BankFileProperties;
import com.scrooge.crm.clientmanagement.infrastructure.bankfiles.BankFileStoreConfig;
import com.scrooge.crm.clientmanagement.infrastructure.config.TimeConfig;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.ImportInvocation;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.PostgresImportRunLock;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.TransactionImportRunner;
import com.scrooge.crm.clientmanagement.infrastructure.serialization.JacksonSanitizedJson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * Minimal, headless Spring Boot context for a one-off transaction import run: the scheduled import
 * task runs {@link #main}, and the local {@code demo/transaction-scenarios} bootstrap builds the same
 * context. It imports the bank's transaction files and needs no core-banking URL or OAuth identity.
 * It boots <strong>only</strong> the beans on the import path, so the worker process cannot
 * accidentally start a servlet container, a scheduler, or an outbox dispatcher that belongs to the
 * continuously running ECS service.
 *
 * <p>
 * This class lives in {@code com.scrooge.crm.importer}, outside the {@code
 * com.scrooge.crm.clientmanagement} package scanned by the HTTP application, so it is never picked up
 * as a nested configuration by the ECS service context. The context is deliberately NOT
 * {@link com.scrooge.crm.clientmanagement.ClientManagementApplication}: scanning the full application
 * would instantiate the web security filter chain, every scheduler, and every outbox dispatcher,
 * each of which depends on the ECS-owned runtime. The explicit {@link Import} set keeps the run's
 * blast radius to the import orchestration, chunk processing, transaction persistence, and import
 * audit intent.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@EnableConfigurationProperties(BankFileProperties.class)
@EnableJpaRepositories(basePackages = "com.scrooge.crm.clientmanagement.domain")
@EntityScan(basePackages = "com.scrooge.crm.clientmanagement.domain")
@Import({
    TimeConfig.class,
    BankFileStoreConfig.class,
    BankFileImportService.class,
    PostgresImportRunLock.class,
    ImportPageProcessor.class,
    ImportRunLifecycleService.class,
    ImportAuditRecorder.class,
    TransactionImportService.class,
    JacksonSanitizedJson.class,
    TransactionPageCacheConfig.class
})
public class CoreBankingImportApplication {

    private static final Logger log = LoggerFactory.getLogger(CoreBankingImportApplication.class);

    /**
     * One import invocation, as the scheduled import task starts it. The exit status is 1 only when a
     * run failed, so ECS shows that task as failed; a run with rejected records, a skipped duplicate
     * file, an empty inbox, or an invocation skipped because another run held the import lock exits 0.
     */
    public static void main(String[] args) {
        int status;
        try (var context = new SpringApplicationBuilder(CoreBankingImportApplication.class)
                .profiles("importer")
                .run(args)) {
            ImportInvocation invocation = context.getBean(TransactionImportRunner.class).runImport();
            if (invocation.lockHeldElsewhere()) {
                log.info("Another import run holds the lock; nothing to do");
            }
            status = invocation.exitStatus();
        }
        System.exit(status);
    }

    /**
     * The legal entity whose transactions this run imports, from the bank file settings
     * ({@code CRM_LEGAL_ENTITY_ID}). Binding it here rather than through {@code UserManagementConfig}
     * keeps the headless importer context off the User Management audit/authorization clients, which
     * it never calls.
     */
    @Bean
    LegalEntityContext bankFileLegalEntityContext(BankFileProperties properties) {
        return new LegalEntityContext(properties.legalEntityId());
    }
}

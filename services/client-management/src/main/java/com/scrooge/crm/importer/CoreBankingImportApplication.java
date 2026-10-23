package com.scrooge.crm.importer;

import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpointStore;
import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunLifecycleService;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionImportService;
import com.scrooge.crm.clientmanagement.infrastructure.config.CoreBankingConfig;
import com.scrooge.crm.clientmanagement.infrastructure.config.CoreBankingProperties;
import com.scrooge.crm.clientmanagement.infrastructure.config.TimeConfig;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.CoreBankingImportService;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.SimulatorChangesAdapter;
import com.scrooge.crm.clientmanagement.infrastructure.serialization.JacksonSanitizedJson;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * Minimal, headless Spring Boot context for a one-off core-banking import run (used by the local
 * {@code demo/transaction-scenarios} bootstrap). It boots <strong>only</strong> the
 * beans on the core-banking import path, so the worker process cannot accidentally start a servlet
 * container, a scheduler, or an outbox dispatcher that belongs to the continuously running ECS
 * service.
 *
 * <p>
 * This class lives in {@code com.scrooge.crm.importer}, outside the {@code
 * com.scrooge.crm.clientmanagement} package scanned by the HTTP application, so it is never picked up
 * as a nested configuration by the ECS service context. The context is deliberately NOT
 * {@link com.scrooge.crm.clientmanagement.ClientManagementApplication}: scanning the full application
 * would instantiate the web security filter chain, every scheduler, and every outbox dispatcher,
 * each of which depends on the ECS-owned runtime. The explicit {@link Import} set keeps the run's
 * blast radius to the import orchestration, page processing, checkpoint, transaction persistence, and
 * import audit intent.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@EnableConfigurationProperties(CoreBankingProperties.class)
@EnableJpaRepositories(basePackages = "com.scrooge.crm.clientmanagement.domain")
@EntityScan(basePackages = "com.scrooge.crm.clientmanagement.domain")
@Import({
    ImporterOAuthConfig.class,
    TimeConfig.class,
    CoreBankingConfig.class,
    SimulatorChangesAdapter.class,
    CoreBankingImportService.class,
    ImportCheckpointStore.class,
    ImportPageProcessor.class,
    ImportRunLifecycleService.class,
    ImportAuditRecorder.class,
    TransactionImportService.class,
    JacksonSanitizedJson.class
})
public class CoreBankingImportApplication {

    /**
     * The importer's legal entity comes from the core-banking configuration. Binding it here rather
     * than through {@code UserManagementConfig} keeps the headless importer context off the
     * User Management audit/authorization clients, which it never calls.
     */
    @Bean
    LegalEntityContext legalEntityContext(CoreBankingProperties properties) {
        return new LegalEntityContext(properties.legalEntityId());
    }
}

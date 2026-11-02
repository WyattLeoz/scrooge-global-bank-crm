package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.infrastructure.bankfiles.BankFileImportService;
import com.scrooge.crm.clientmanagement.infrastructure.config.CoreBankingProperties;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.CoreBankingImportService;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.SimulatorChangesAdapter;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.TransactionImportRunner;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The web service reads bank files by default ({@code crm.transaction-import.source=files}), so it
 * starts without any core banking connection setting: none of the change-stream beans exist, and the
 * file importer is built only when something starts an import.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class TransactionImportSourceIT {

    @Autowired
    private ApplicationContext context;

    @Test
    void theWebServiceUsesTheFileImporterAndNoCoreBankingConnection() {
        for (Class<?> httpSource : new Class<?>[] {
            CoreBankingProperties.class, CoreBankingImportService.class, SimulatorChangesAdapter.class
        }) {
            assertThat(context.getBeanNamesForType(httpSource))
                .as("%s belongs to the api source only", httpSource.getSimpleName())
                .isEmpty();
        }
        assertThat(context.getBeanNamesForType(TransactionImportRunner.class, true, false)).hasSize(1);
        assertThat(context.getType(context.getBeanNamesForType(TransactionImportRunner.class, true, false)[0]))
            .isAssignableTo(BankFileImportService.class);
    }
}

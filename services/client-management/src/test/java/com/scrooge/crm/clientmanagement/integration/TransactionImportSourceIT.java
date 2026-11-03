package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.infrastructure.bankfiles.BankFileImportService;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.TransactionImportRunner;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The web service's importer reads bank files, and it starts without any core-banking setting: the
 * test profile sets none, and the file importer is built only when something starts an import.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class TransactionImportSourceIT {

    @Autowired
    private ApplicationContext context;

    @Test
    void theWebServiceUsesTheFileImporter() {
        assertThat(context.getBeanNamesForType(TransactionImportRunner.class, true, false)).hasSize(1);
        assertThat(context.getType(context.getBeanNamesForType(TransactionImportRunner.class, true, false)[0]))
            .isAssignableTo(BankFileImportService.class);
    }
}

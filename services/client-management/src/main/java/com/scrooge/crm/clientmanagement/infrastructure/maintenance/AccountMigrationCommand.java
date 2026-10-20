package com.scrooge.crm.clientmanagement.infrastructure.maintenance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationManifest;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationSource;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrator;
import com.scrooge.crm.clientmanagement.infrastructure.consolidation.AccountMigrationSourceFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * One-shot account cutover command, matching the existing non-web maintenance-command pattern.
 *
 * <p>
 * It reads the retired Account Management database through the read-only snapshot factory and writes
 * the combined Client Management database through {@link AccountMigrator}. It emits only the
 * counts-and-digests manifest; no account or client payload is logged. It is selected with
 * {@code --crm.maintenance.command=migrate-account-ownership} on a non-web application run.
 */
@Component
@ConditionalOnNotWebApplication
@ConditionalOnProperty(name = "crm.maintenance.command", havingValue = "migrate-account-ownership")
public class AccountMigrationCommand implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(AccountMigrationCommand.class);
    private static final ObjectMapper MANIFEST_MAPPER =
        JsonMapper.builder().addModule(new JavaTimeModule()).build();

    private final AccountMigrationSourceFactory sourceFactory;
    private final AccountMigrator migrator;
    private final ConfigurableApplicationContext applicationContext;

    public AccountMigrationCommand(
        AccountMigrationSourceFactory sourceFactory,
        AccountMigrator migrator,
        ConfigurableApplicationContext applicationContext
    ) {
        this.sourceFactory = sourceFactory;
        this.migrator = migrator;
        this.applicationContext = applicationContext;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        try {
            AccountMigrationSource source = sourceFactory.open();
            AccountMigrationManifest manifest = migrator.migrate(source);
            LOG.info("account migration manifest {}", manifestJson(manifest));
        } finally {
            applicationContext.close();
        }
    }

    private String manifestJson(AccountMigrationManifest manifest) {
        try {
            return MANIFEST_MAPPER.writeValueAsString(manifest);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("cannot serialize the account migration manifest", failure);
        }
    }
}

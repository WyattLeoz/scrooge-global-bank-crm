package com.scrooge.crm.clientmanagement.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for the one-shot account cutover command.
 *
 * <p>
 * The source is Account Management's database, reached through a dedicated read-only credential
 * ({@code CRM_ACCOUNT_MIGRATION_SOURCE_*}); it is never the Client Management writer. The legal
 * entity comes from trusted deployment configuration ({@code CRM_LEGAL_ENTITY_ID}). Requirements are
 * validated when the command opens the snapshot, not at bean construction, so an ordinary web
 * deployment that does not run the cutover still starts with no source credential configured.
 */
@ConfigurationProperties(prefix = "crm.account-migration")
public record AccountMigrationProperties(
    String sourceSystem,
    String sourceUrl,
    String sourceUsername,
    String sourcePassword,
    String legalEntityId
) {

    public AccountMigrationProperties {
        if (sourceSystem == null || sourceSystem.isBlank()) {
            sourceSystem = "ACCOUNT-MANAGEMENT";
        }
    }
}

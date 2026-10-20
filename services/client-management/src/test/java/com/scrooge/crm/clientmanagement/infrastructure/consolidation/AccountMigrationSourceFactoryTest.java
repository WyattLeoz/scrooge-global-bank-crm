package com.scrooge.crm.clientmanagement.infrastructure.consolidation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.infrastructure.config.AccountMigrationProperties;
import org.junit.jupiter.api.Test;

/**
 * Unit proof that the read-only source snapshot fails closed when its dedicated credential is not
 * configured, so the cutover cannot fall back to the Client Management writer.
 */
class AccountMigrationSourceFactoryTest {

    @Test
    void failsClosedWhenReadOnlySourceUrlIsMissing() {
        var factory = new AccountMigrationSourceFactory(
            new AccountMigrationProperties("ACCOUNT-MANAGEMENT", "", "readonly-user", "pw", "SG-TEST-ENTITY"));

        assertThatThrownBy(factory::open)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CRM_ACCOUNT_MIGRATION_SOURCE_URL");
    }

    @Test
    void failsClosedWhenReadOnlyUsernameIsMissing() {
        var factory = new AccountMigrationSourceFactory(
            new AccountMigrationProperties("ACCOUNT-MANAGEMENT", "jdbc:postgresql://host:5432/db", "", "pw",
                "SG-TEST-ENTITY"));

        assertThatThrownBy(factory::open)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CRM_ACCOUNT_MIGRATION_SOURCE_USERNAME");
    }

    @Test
    void failsClosedWhenLegalEntityIsMissing() {
        var factory = new AccountMigrationSourceFactory(
            new AccountMigrationProperties("ACCOUNT-MANAGEMENT", "jdbc:postgresql://host:5432/db", "readonly-user",
                "pw", ""));

        assertThatThrownBy(factory::open)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CRM_LEGAL_ENTITY_ID");
    }

    @Test
    void defaultsTheSourceSystemWhenUnset() {
        var properties = new AccountMigrationProperties(null, "url", "user", "pw", "SG-TEST-ENTITY");

        assertThat(properties.sourceSystem()).isEqualTo("ACCOUNT-MANAGEMENT");
    }
}

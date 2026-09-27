package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Protects the role-column invariants in the checked-in Flyway baseline. */
class RoleSchemaContractTest {

    private static final Path BASELINE = Path.of("src/main/resources/db/migration/user-management/V1__baseline.sql");

    @Test
    void roleColumnIsRequiredAndLimitedToTheCanonicalRoles() throws IOException {
        String migration = Files.readString(BASELINE);

        assertThat(migration).contains("role            VARCHAR(20)  NOT NULL");
        assertThat(migration).contains("CONSTRAINT ck_crm_user_role   CHECK (role IN ('ROOT_ADMIN', 'ADMIN', 'AGENT'))");
    }
}

package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * Docker-free structural evidence for the Phase 4 import audit migration. Testcontainers
 * integration tests are skipped when Docker is unavailable, so this test proves the required table,
 * constraints, and indexes are present in the reviewed migration SQL. It never claims an executed
 * database check passed.
 */
class ImportAuditMigrationContractTest {

    private static final Path MIGRATIONS =
        Path.of("src/main/resources/db/migration/client-management");

    @Test
    void importAuditMigrationDefinesSanitizedDurableIntent() throws IOException {
        String sql = read("V10__create_import_audit_outbox.sql");

        assertThat(sql).contains("CREATE TABLE import_audit_outbox");
        // Sanitized field set only: no token, secret, amount, description, or raw payload column.
        assertThat(sql).contains("action VARCHAR(40) NOT NULL");
        assertThat(sql).contains("outcome VARCHAR(20) NOT NULL");
        assertThat(sql).contains("reason_category VARCHAR(40)");
        assertThat(sql).contains("run_id UUID");
        assertThat(sql.toLowerCase(Locale.ROOT)).doesNotContain("amount", "currency", "description",
            "client_secret", "access_token");
        // Delivery state mirrors the other audit outboxes.
        assertThat(sql).contains("uq_import_audit_outbox_operation UNIQUE (operation_id)");
        assertThat(sql).contains("ck_import_audit_outbox_action CHECK");
        assertThat(sql).contains("ck_import_audit_outbox_outcome CHECK");
        assertThat(sql).contains("ck_import_audit_outbox_delivery_status CHECK");
        // The action vocabulary is the two approved import audit actions only.
        assertThat(sql).contains("'TRANSACTION_IMPORT_RUN'", "'TRANSACTION_IMPORT_CURSOR_RESET'");
        // A dispatch work-queue index, as on the other audit outboxes.
        assertThat(sql).contains("ix_import_audit_outbox_pending");
        // Retention never selects an audit outbox.
        assertThat(sql.toLowerCase(Locale.ROOT)).doesNotContain("delete from import_run",
            "delete from import_rejection", "delete from bank_transaction");
    }

    private String read(String file) throws IOException {
        return Files.readString(MIGRATIONS.resolve(file));
    }
}

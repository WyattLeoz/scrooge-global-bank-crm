package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * Docker-free structural evidence for the Phase 1 migrations. Testcontainers integration tests are
 * skipped in this environment, so this test proves the required tables, constraints, indexes,
 * triggers, and retention columns are present in the reviewed migration SQL. It never claims an
 * executed database check passed.
 */
class ConsolidationMigrationContractTest {

    private static final Path MIGRATIONS =
        Path.of("src/main/resources/db/migration/client-management");

    @Test
    void accountOwnershipMigrationDefinesOwnershipAndLifecycleGuarantees() throws IOException {
        String sql = read("V5__create_account_ownership.sql");

        assertThat(sql).contains("CREATE TABLE bank_account");
        // Preserved source columns and state.
        assertThat(sql).contains("account_id UUID NOT NULL");
        assertThat(sql).contains("client_id UUID NOT NULL");
        assertThat(sql).contains("record_version BIGINT NOT NULL DEFAULT 0");
        assertThat(sql).contains("deleted_at TIMESTAMPTZ");
        // Ownership: account+client unique key and foreign keys.
        assertThat(sql).contains("CONSTRAINT uq_bank_account_id_client UNIQUE (account_id, client_id)");
        assertThat(sql).contains("CONSTRAINT fk_bank_account_client FOREIGN KEY (legal_entity_id, client_id)");
        assertThat(sql).contains("REFERENCES client (legal_entity_id, client_id)");
        // Retains soft-deleted rows and blocks hard deletion / association change.
        assertThat(sql).contains("CONSTRAINT ck_bank_account_deleted CHECK (deleted_at IS NULL OR deleted_at >= created_at)");
        assertThat(sql).contains("BEFORE DELETE ON bank_account");
        assertThat(sql).contains("BEFORE UPDATE ON bank_account");
        // Active-account index preserved from the source schema.
        assertThat(sql).contains("ix_bank_account_client_active");
        // Account audit + reservation-commit intent tables.
        assertThat(sql).contains("CREATE TABLE account_audit_outbox");
        assertThat(sql).contains("uq_account_audit_outbox_operation_action_actor UNIQUE (operation_id, action, actor_id)");
        assertThat(sql).contains("CREATE TABLE account_reservation_commit_outbox");
    }

    @Test
    void transactionImportMigrationDefinesIdentityOwnershipMoneyAndRetention() throws IOException {
        String sql = read("V6__create_transaction_import_model.sql");

        assertThat(sql).contains("CREATE TABLE bank_transaction");
        // CRM UUID primary key and unique source identity.
        assertThat(sql).contains("transaction_id UUID NOT NULL");
        assertThat(sql).contains("CONSTRAINT uq_bank_transaction_source_identity UNIQUE (source_system, bank_transaction_id)");
        // Ownership proof: account belongs to client; client belongs to legal entity.
        assertThat(sql).contains("CONSTRAINT fk_bank_transaction_account_owner FOREIGN KEY (account_id, client_id)");
        assertThat(sql).contains("REFERENCES bank_account (account_id, client_id)");
        assertThat(sql).contains("CONSTRAINT fk_bank_transaction_client_entity FOREIGN KEY (legal_entity_id, client_id)");
        // Money, currency, status, and enum rules.
        assertThat(sql).contains("amount NUMERIC(19,4) NOT NULL");
        assertThat(sql).contains("CONSTRAINT ck_bank_transaction_amount_positive CHECK (amount > 0)");
        assertThat(sql).contains("ck_bank_transaction_currency_iso4217 CHECK (currency ~ '^[A-Z]{3}$')");
        assertThat(sql).contains("CK (type IN ('DEPOSIT', 'WITHDRAWAL'))");
        assertThat(sql).contains("ck_bank_transaction_status CHECK (status IN ('COMPLETED', 'PENDING', 'FAILED'))");
        // Timezone-aware instants.
        assertThat(sql).contains("occurred_at TIMESTAMPTZ NOT NULL");
        assertThat(sql).contains("source_updated_at TIMESTAMPTZ");
        assertThat(sql).contains("imported_at TIMESTAMPTZ NOT NULL");
        // Immutability triggers.
        assertThat(sql).contains("BEFORE DELETE ON bank_transaction");
        assertThat(sql).contains("BEFORE UPDATE ON bank_transaction");
        assertThat(sql).contains("validate_transaction_currency");
        // Supporting import state, checkpoint uniqueness, business events, migration ledger.
        assertThat(sql).contains("CREATE TABLE import_checkpoint");
        assertThat(sql).contains("uq_import_checkpoint_source_entity UNIQUE (source_system, legal_entity_id)");
        assertThat(sql).contains("CREATE TABLE import_run");
        assertThat(sql).contains("expires_at TIMESTAMPTZ NOT NULL");
        assertThat(sql).contains("CREATE TABLE import_rejection");
        assertThat(sql).contains("CREATE TABLE business_event_outbox");
        assertThat(sql).contains("payload JSONB NOT NULL");
        assertThat(sql).contains("CREATE TABLE account_migration_ledger");
        assertThat(sql).contains("CONSTRAINT fk_account_migration_ledger_target FOREIGN KEY (target_account_id)");
        // 30-day retention indexes for operational data; audit tables are not referenced.
        assertThat(sql).contains("ix_import_run_expiry");
        assertThat(sql).contains("ix_import_rejection_expiry");
        assertThat(sql.toLowerCase(Locale.ROOT)).doesNotContain("delete from audit_outbox");
    }

    @Test
    void transactionReadAuditMigrationDefinesSanitizedDurableIntent() throws IOException {
        String sql = read("V9__create_transaction_read_audit_outbox.sql");

        assertThat(sql).contains("CREATE TABLE transaction_read_audit_outbox");
        // Sanitized field set only: the entity carries no amount, description, or raw payload column
        // (the Docker-backed TransactionApiAuthorizationIT asserts the real column list).
        assertThat(sql).contains("action VARCHAR(40) NOT NULL");
        assertThat(sql).contains("outcome VARCHAR(20) NOT NULL");
        assertThat(sql).contains("reason_category VARCHAR(40)");
        assertThat(sql).contains("transaction_id UUID");
        assertThat(sql).contains("account_id UUID");
        // Delivery state mirrors the account and authorization audit outboxes.
        assertThat(sql).contains("CONSTRAINT ck_transaction_read_audit_outbox_action CHECK");
        assertThat(sql).contains("CONSTRAINT ck_transaction_read_audit_outbox_outcome CHECK");
        assertThat(sql).contains("CONSTRAINT uq_transaction_read_audit_outbox_operation UNIQUE (operation_id)");
        // The action vocabulary is the two approved read actions only.
        assertThat(sql).contains("'TRANSACTIONS_LISTED'", "'TRANSACTION_READ'");
    }

    @Test
    void importerGrantMigrationIsLimitedToTheImportPath() throws IOException {
        String sql = read("V12__grant_importer_least_privilege.sql");

        assertThat(sql)
            .contains("GRANT USAGE ON SCHEMA client_management TO crm_client_importer")
            .contains("GRANT SELECT ON TABLE client_management.client TO crm_client_importer")
            .contains("GRANT SELECT ON TABLE client_management.bank_account TO crm_client_importer")
            .contains("client_management.bank_transaction TO crm_client_importer")
            .contains("client_management.import_checkpoint TO crm_client_importer")
            .contains("client_management.import_run TO crm_client_importer")
            .contains("client_management.import_rejection TO crm_client_importer")
            .contains("client_management.business_event_outbox TO crm_client_importer")
            .contains("client_management.import_audit_outbox TO crm_client_importer")
            .doesNotContain("GRANT ALL", "client_management.email_event", "client_management.account_migration_ledger");
    }

    @Test
    void clientDocumentStatusMigrationDefinesStatusCheckConstraint() throws IOException {
        String sql = read("V23__add_client_document_status_constraint.sql");

        assertThat(sql).contains("ALTER TABLE client_document");
        assertThat(sql).contains("CONSTRAINT ck_client_document_status");
        assertThat(sql).contains("CHECK (status IN ('PENDING', 'READ', 'PROCESSED', 'FAILED', 'UNSUPPORTED', 'REJECTED'))");
    }

    @Test
    void clientIdUniqueConstraintAndForeignKeysRemovedInV24() throws IOException {
        String sql = read("V24__remove_client_id_unique_constraint.sql");

        assertThat(sql).contains("ALTER TABLE client_verification_token DROP CONSTRAINT IF EXISTS fk_token_client");
        assertThat(sql).contains("ALTER TABLE client_document DROP CONSTRAINT IF EXISTS fk_document_client");
        assertThat(sql).contains("ALTER TABLE client DROP CONSTRAINT IF EXISTS uq_client_client_id");
    }

    private String read(String file) throws IOException {
        return Files.readString(MIGRATIONS.resolve(file));
    }
}

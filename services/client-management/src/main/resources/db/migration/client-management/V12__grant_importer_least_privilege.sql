-- Phase 5 Task 5.2: grant the dedicated importer only the relations used by the headless import path.
--
-- The one-shot database provisioner creates the LOGIN role before Flyway runs. Creating a NOLOGIN
-- role here keeps local/Testcontainers migrations self-contained, while a production migration run
-- fails unless its database principal can create the missing prerequisite role.

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'crm_client_importer') THEN
        CREATE ROLE crm_client_importer
            NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS;
    END IF;
END
$$;

GRANT USAGE ON SCHEMA client_management TO crm_client_importer;

-- Ownership lookups used to validate every imported transaction.
GRANT SELECT ON TABLE client_management.client TO crm_client_importer;
GRANT SELECT ON TABLE client_management.bank_account TO crm_client_importer;

-- Mutable import state. Hard deletion of bank transactions is prohibited by the schema trigger.
GRANT SELECT, INSERT, UPDATE ON TABLE client_management.bank_transaction TO crm_client_importer;
GRANT SELECT, INSERT, UPDATE ON TABLE client_management.import_checkpoint TO crm_client_importer;
GRANT SELECT, INSERT, UPDATE ON TABLE client_management.import_run TO crm_client_importer;

-- Append-only evidence emitted by the import path. ECS-owned dispatchers retain update ownership.
GRANT SELECT, INSERT ON TABLE client_management.import_rejection TO crm_client_importer;
GRANT SELECT, INSERT ON TABLE client_management.business_event_outbox TO crm_client_importer;
GRANT SELECT, INSERT ON TABLE client_management.import_audit_outbox TO crm_client_importer;

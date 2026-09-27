\set ON_ERROR_STOP on
\getenv database_name CRM_DB_NAME

SELECT 'CREATE ROLE crm_client_migrator LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'crm_client_migrator')
\gexec

SELECT 'CREATE ROLE crm_client_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'crm_client_app')
\gexec

ALTER ROLE crm_client_migrator WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION;
ALTER ROLE crm_client_app WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION;

REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE CREATE ON SCHEMA public FROM crm_client_app;
GRANT CONNECT ON DATABASE :"database_name" TO crm_client_migrator, crm_client_app;

-- Client Management owns one named schema rather than public, so its tables (including
-- audit_outbox) cannot collide with another service's if databases are ever shared.
CREATE SCHEMA IF NOT EXISTS client_management AUTHORIZATION crm_client_migrator;
REVOKE ALL ON SCHEMA client_management FROM PUBLIC;
GRANT USAGE ON SCHEMA client_management TO crm_client_app;
ALTER ROLE crm_client_app SET search_path = client_management;
ALTER ROLE crm_client_migrator SET search_path = client_management;

ALTER DEFAULT PRIVILEGES FOR ROLE crm_client_migrator IN SCHEMA client_management
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO crm_client_app;
ALTER DEFAULT PRIVILEGES FOR ROLE crm_client_migrator IN SCHEMA client_management
  GRANT USAGE, SELECT ON SEQUENCES TO crm_client_app;

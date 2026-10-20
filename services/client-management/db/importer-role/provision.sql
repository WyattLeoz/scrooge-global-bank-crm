\set ON_ERROR_STOP on
\getenv database_name CRM_DB_NAME

SELECT 'CREATE ROLE crm_client_importer LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'crm_client_importer')
\gexec

ALTER ROLE crm_client_importer
  WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS;

GRANT CONNECT ON DATABASE :"database_name" TO crm_client_importer;
CREATE SCHEMA IF NOT EXISTS client_management;
REVOKE ALL ON SCHEMA client_management FROM PUBLIC;
ALTER ROLE crm_client_importer SET search_path = client_management;

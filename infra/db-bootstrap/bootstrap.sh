#!/bin/sh
set -eu

: "${CRM_DB_HOST:?CRM_DB_HOST is required}"
: "${CRM_DB_NAME:?CRM_DB_NAME is required}"
: "${CRM_DB_ADMIN_PASSWORD:?CRM_DB_ADMIN_PASSWORD is required}"
: "${CRM_DB_APP_PASSWORD:?CRM_DB_APP_PASSWORD is required}"
: "${CRM_DB_MIGRATOR_PASSWORD:?CRM_DB_MIGRATOR_PASSWORD is required}"

export PGPASSWORD="$CRM_DB_ADMIN_PASSWORD"
: "${PGSSLMODE:=require}"
export PGSSLMODE

psql -X -q -v ON_ERROR_STOP=1 \
  -h "$CRM_DB_HOST" -U crm_admin -d "$CRM_DB_NAME" \
  -f /opt/bootstrap/bootstrap.sql

printf '%s\n%s\n' "$CRM_DB_APP_PASSWORD" "$CRM_DB_APP_PASSWORD" |
  psql -X -q -v ON_ERROR_STOP=1 \
    -h "$CRM_DB_HOST" -U crm_admin -d "$CRM_DB_NAME" \
    -c '\password crm_client_app'

printf '%s\n%s\n' "$CRM_DB_MIGRATOR_PASSWORD" "$CRM_DB_MIGRATOR_PASSWORD" |
  psql -X -q -v ON_ERROR_STOP=1 \
    -h "$CRM_DB_HOST" -U crm_admin -d "$CRM_DB_NAME" \
    -c '\password crm_client_migrator'

unset PGPASSWORD CRM_DB_ADMIN_PASSWORD CRM_DB_APP_PASSWORD CRM_DB_MIGRATOR_PASSWORD

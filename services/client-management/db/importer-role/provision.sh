#!/bin/sh
set -eu

: "${CRM_DB_HOST:?CRM_DB_HOST is required}"
: "${CRM_DB_NAME:?CRM_DB_NAME is required}"
: "${CRM_DB_ADMIN_USERNAME:?CRM_DB_ADMIN_USERNAME is required}"
: "${CRM_DB_ADMIN_PASSWORD:?CRM_DB_ADMIN_PASSWORD is required}"
: "${CRM_IMPORT_DB_USERNAME:?CRM_IMPORT_DB_USERNAME is required}"
: "${CRM_IMPORT_DB_SECRET_ARN:?CRM_IMPORT_DB_SECRET_ARN is required}"
: "${AWS_REGION:?AWS_REGION is required}"

if [ "$CRM_IMPORT_DB_USERNAME" != "crm_client_importer" ]; then
  printf '%s\n' "CRM_IMPORT_DB_USERNAME must be crm_client_importer" >&2
  exit 1
fi

export PGPASSWORD="$CRM_DB_ADMIN_PASSWORD"
: "${PGSSLMODE:=require}"
export PGSSLMODE

CRM_IMPORT_DB_PASSWORD=$(openssl rand -base64 48)

psql -X -q -v ON_ERROR_STOP=1 \
  -h "$CRM_DB_HOST" -U "$CRM_DB_ADMIN_USERNAME" -d "$CRM_DB_NAME" \
  -f /opt/client-management/provision-importer-role.sql

printf '%s\n%s\n' "$CRM_IMPORT_DB_PASSWORD" "$CRM_IMPORT_DB_PASSWORD" |
  psql -X -q -v ON_ERROR_STOP=1 \
    -h "$CRM_DB_HOST" -U "$CRM_DB_ADMIN_USERNAME" -d "$CRM_DB_NAME" \
    -c '\password crm_client_importer'

printf '{"username":"%s","password":"%s"}' \
  "$CRM_IMPORT_DB_USERNAME" "$CRM_IMPORT_DB_PASSWORD" |
  aws secretsmanager put-secret-value \
    --region "$AWS_REGION" \
    --secret-id "$CRM_IMPORT_DB_SECRET_ARN" \
    --secret-string file:///dev/stdin >/dev/null

unset PGPASSWORD CRM_DB_ADMIN_PASSWORD CRM_IMPORT_DB_PASSWORD

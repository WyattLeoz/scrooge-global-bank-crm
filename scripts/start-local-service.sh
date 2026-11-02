#!/usr/bin/env bash
# Shared implementation for the two service-local entry points. Never source .env as shell code.
set -euo pipefail

fail() { printf 'Error: %s\n' "$*" >&2; exit 1; }
service="${1:-}"
case "$service" in user-management|client-management) shift ;; *) fail 'Use a service start-local.sh entry point.' ;; esac
bootstrap=false
case "${1:-}" in
  --help|-h)
    printf 'Usage: bash services/%s/start-local.sh [--check%s]\n' "$service" "$([[ "$service" == user-management ]] && printf '|--bootstrap-root' || true)"
    printf 'Starts the existing PostgreSQL volume, waits for health, then runs Maven in the foreground.\n'
    printf '%s\n' '--check validates local prerequisites/configuration without starting containers or Java.'
    exit 0 ;;
  --bootstrap-root) [[ "$service" == user-management ]] || fail 'Only User Management supports --bootstrap-root.'; bootstrap=true ;;
  --check|'') ;;
  *) fail 'Unknown option. Use --help.' ;;
esac
[[ $# -le 1 ]] || fail 'Pass only one option.'
check_only=false
[[ "${1:-}" != --check ]] || check_only=true
repo_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repo_dir/services/$service"

if [[ ! -f .env ]]; then
  if "$check_only"; then fail "Missing services/$service/.env. Run without --check to create the template."; fi
  (umask 077; set -o noclobber; cat .env.example > .env)
  fail "Created services/$service/.env. Fill in the real test settings (see docs/local-start.md), then rerun."
fi

for command in java mvn docker python3 curl; do
  command -v "$command" >/dev/null 2>&1 || fail "Install $command and put it on PATH before retrying."
done
maven_info="$(mvn --version 2>&1)" || fail 'Maven could not start. Check JAVA_HOME and PATH.'
if ! printf '%s\n' "$maven_info" | grep -Eq 'Java version: 25([., ]|$)'; then
  fail 'Maven must use Java 25. Install JDK 25 and set JAVA_HOME (macOS: export JAVA_HOME=$(/usr/libexec/java_home -v 25)).'
fi
if ! printf '%s\n' "$maven_info" | grep -Eq 'Apache Maven (3\.(9|[1-9][0-9])\.|[4-9]\.)'; then
  fail 'Maven 3.9 or newer is required.'
fi
docker info >/dev/null 2>&1 || fail 'Docker is unavailable. Start Docker Desktop, wait for its engine, then retry.'
docker compose version >/dev/null 2>&1 || fail 'Install Docker Compose v2 (included in Docker Desktop).'

# Bootstrap only queues local intent. These unused adapters still require nonempty Spring
# configuration, but their workers must be disabled before both validation and Java startup.
# Process-local placeholders never modify .env or provision a remote resource.
if "$bootstrap"; then
  export IDENTITY_DISPATCHER_ENABLED=false AUDIT_DISPATCHER_ENABLED=false NOTIFICATION_DISPATCHER_ENABLED=false
  export AUDIT_TABLE_NAME=bootstrap-delivery-disabled
  export VERIFICATION_SECRET_ID=bootstrap-delivery-disabled
  export NOTIFICATION_SENDER_ADDRESS=no-reply@example.invalid
fi

# Emit only non-secret startup metadata. Environment overrides match Spring/Compose precedence.
settings="$(python3 - "$service" "$bootstrap" <<'PY'
import base64
import os
import re
import sys
from pathlib import Path
from urllib.parse import urlparse

service, bootstrap = sys.argv[1:]
values = {}
for number, raw in enumerate(Path('.env').read_text().splitlines(), 1):
    line = raw.strip()
    if not line or line.startswith(('#', '!')):
        continue
    if '=' not in line or line.startswith('export '):
        sys.exit(f'Error: .env line {number} must use plain KEY=value; do not use export.')
    key, value = line.split('=', 1)
    if value.startswith(('"', "'")) or '\\' in value:
        sys.exit(f'Error: .env line {number}: use unquoted values without backslash escapes for this launcher.')
    values[key.strip()] = value.strip()
values.update(os.environ)
errors = []
def require(key, placeholder_ok=False):
    value = values.get(key, '')
    if not value or (not placeholder_ok and re.search(
        r'<|>|your-|replace-with|not-configured|EXAMPLE|example[-.]', value, re.I)):
        errors.append(f'{key}: missing or still an example value')
    return value
def enabled(key, default='false'):
    return values.get(key, default).lower() == 'true'
def stop():
    if errors:
        sys.exit('Configuration needs attention (values hidden):\n  ' + '\n  '.join(errors))

for key in ('DB_NAME', 'DB_USERNAME', 'DB_PASSWORD', 'DB_URL', 'AWS_REGION'):
    require(key)
port = values.get('SERVER_PORT', '8081' if service == 'user-management' else '8080')
dbport = values.get('DB_HOST_PORT', '5433' if service == 'user-management' else '5432')
for key, value in [('SERVER_PORT', port), ('DB_HOST_PORT', dbport)]:
    if not value.isdigit() or not 1 <= int(value) <= 65535:
        errors.append(f'{key}: must be a valid port')
expected = f"jdbc:postgresql://localhost:{dbport}/{values.get('DB_NAME', '')}"
if values.get('DB_URL', '').split('?', 1)[0] != expected:
    errors.append('DB_URL: must target localhost with DB_HOST_PORT and DB_NAME for the Compose database')
if '$' in values.get('DB_PASSWORD', ''):
    errors.append('DB_PASSWORD: use a local password without $ to avoid Compose interpolation differences')
if values.get('AWS_PROFILE') and not os.environ.get('AWS_PROFILE'):
    errors.append('AWS_PROFILE: export it in the terminal; setting it only in .env does not select the SDK profile')
for key in ('SPRING_PROFILES_ACTIVE', 'SPRING_CONFIG_LOCATION', 'SPRING_CONFIG_ADDITIONAL_LOCATION',
            'SPRING_APPLICATION_JSON', 'SPRING_MAIN_WEB_APPLICATION_TYPE', 'CRM_MAINTENANCE_COMMAND'):
    if values.get(key):
        errors.append(f'{key}: unset it for this normal local launcher')

if service == 'user-management':
    keys = ('COGNITO_USER_POOL_ID', 'COGNITO_ISSUER_URI', 'COGNITO_HUMAN_CLIENT_ID',
            'COGNITO_CLIENT_SERVICE_CLIENT_ID', 'COGNITO_ACCOUNT_SERVICE_CLIENT_ID',
            'COGNITO_TRANSACTION_SERVICE_CLIENT_ID', 'LEGAL_ENTITY_ID')
    for key in keys:
        require(key)
    ids = [values.get(key) for key in keys[2:6]]
    if len(set(ids)) != 4:
        errors.append('Cognito human and three machine client IDs must all be distinct')
    require('AUDIT_TABLE_NAME', placeholder_ok=not enabled('AUDIT_DISPATCHER_ENABLED'))
    for key in ('VERIFICATION_SECRET_ID', 'NOTIFICATION_SENDER_ADDRESS'):
        require(key, placeholder_ok=not enabled('NOTIFICATION_DISPATCHER_ENABLED'))
    if bootstrap == 'true':
        require('ROOT_BOOTSTRAP_EMAIL_SECRET_ID')
    elif not enabled('IDENTITY_DISPATCHER_ENABLED'):
        errors.append('IDENTITY_DISPATCHER_ENABLED: set true for invitations and identity synchronization')
    issuer = values.get('COGNITO_ISSUER_URI', '')
    if issuer.rstrip('/') != f"https://cognito-idp.{values.get('AWS_REGION')}.amazonaws.com/{values.get('COGNITO_USER_POOL_ID')}":
        errors.append('COGNITO_ISSUER_URI: must match AWS_REGION and COGNITO_USER_POOL_ID')
    upstream = '-'
else:
    for key in ('CRM_COGNITO_ISSUER_URI', 'CRM_COGNITO_JWK_SET_URI', 'CRM_COGNITO_ALLOWED_CLIENT_IDS',
                'CRM_USER_MANAGEMENT_BASE_URL', 'CRM_USER_MANAGEMENT_TOKEN_URI',
                'CRM_USER_MANAGEMENT_CLIENT_ID', 'CRM_USER_MANAGEMENT_CLIENT_SECRET',
                'CRM_LEGAL_ENTITY_ID', 'CRM_CRYPTO_KEY_ID', 'CRM_CRYPTO_SECRET_KEY', 'CRM_NRIC_INDEX_KEY',
                'CRM_CORE_BANKING_BASE_URL', 'CRM_CORE_BANKING_TOKEN_URI',
                'CRM_CORE_BANKING_CLIENT_ID', 'CRM_CORE_BANKING_CLIENT_SECRET'):
        require(key)
    require('CRM_EVENTBRIDGE_BUS_NAME', placeholder_ok=not enabled('crm.client.business-events.dispatcher-enabled', 'true'))
    if enabled('CRM_EMAIL_DISPATCHER_ENABLED', 'true'):
        require('CRM_SES_FROM_ADDRESS')
    for key in ('CRM_CRYPTO_SECRET_KEY', 'CRM_NRIC_INDEX_KEY'):
        try:
            if len(base64.b64decode(values.get(key, ''), validate=True)) != 32:
                raise ValueError()
        except ValueError:
            errors.append(f'{key}: must be a base64-encoded 32-byte key')
    issuer = values.get('CRM_COGNITO_ISSUER_URI', '')
    if values.get('CRM_COGNITO_JWK_SET_URI') != issuer.rstrip('/') + '/.well-known/jwks.json':
        errors.append('CRM_COGNITO_JWK_SET_URI: must match the configured issuer')
    for suffix in ('READ', 'WRITE'):
        if not values.get(f'CRM_COGNITO_SCOPE_ACCOUNTS_{suffix}', '').startswith('client-management/'):
            errors.append(f'CRM_COGNITO_SCOPE_ACCOUNTS_{suffix}: configure the approved Cognito scope mapping')
    user_env = Path('../user-management/.env')
    if user_env.is_file():
        user_values = {}
        for line in user_env.read_text().splitlines():
            if '=' in line and not line.lstrip().startswith(('#', '!')):
                key, value = line.split('=', 1)
                user_values[key.strip()] = value.strip()
        for client_key, user_key in (
            ('CRM_LEGAL_ENTITY_ID', 'LEGAL_ENTITY_ID'),
            ('CRM_COGNITO_ISSUER_URI', 'COGNITO_ISSUER_URI'),
            ('CRM_COGNITO_ALLOWED_CLIENT_IDS', 'COGNITO_HUMAN_CLIENT_ID'),
            ('CRM_USER_MANAGEMENT_CLIENT_ID', 'COGNITO_CLIENT_SERVICE_CLIENT_ID'),
        ):
            if user_values.get(user_key) and values.get(client_key) != user_values[user_key]:
                errors.append(f'{client_key}: does not match User Management .env {user_key}')
        if user_values.get('AUDIT_TABLE_NAME') == 'not-configured-yet':
            for key in ('CRM_AUDIT_DISPATCHER_ENABLED', 'CRM_ACCOUNT_AUDIT_DISPATCHER_ENABLED',
                        'CRM_TRANSACTION_READ_AUDIT_DISPATCHER_ENABLED', 'CRM_IMPORT_AUDIT_DISPATCHER_ENABLED'):
                if enabled(key, 'true'):
                    errors.append(f'{key}: set false while User Management has no real audit table')
    upstream = values.get('CRM_USER_MANAGEMENT_BASE_URL', '').rstrip('/')
    parsed = urlparse(upstream)
    if parsed.scheme not in ('http', 'https') or not parsed.hostname or parsed.username or parsed.password or parsed.query or parsed.fragment:
        errors.append('CRM_USER_MANAGEMENT_BASE_URL: must be an HTTP(S) service origin without credentials')
stop()
print(port)
print(values['AWS_REGION'])
print(upstream)
print(dbport)
PY
)" || exit 1
server_port="$(printf '%s\n' "$settings" | sed -n '1p')"
aws_region="$(printf '%s\n' "$settings" | sed -n '2p')"
upstream="$(printf '%s\n' "$settings" | sed -n '3p')"
db_port="$(printf '%s\n' "$settings" | sed -n '4p')"

# Spring imports .env as properties, not process environment. The AWS login credential
# provider builds its own client and needs the SDK region chain to see this setting too.
export AWS_REGION="$aws_region"

# A host PostgreSQL can shadow Docker's wildcard listener on localhost. Compose health only
# checks inside the container and cannot detect that Java would reach a different server.
if command -v lsof >/dev/null 2>&1; then
  listeners="$(lsof -nP -iTCP:"$db_port" -sTCP:LISTEN -F c 2>/dev/null || true)"
  if printf '%s\n' "$listeners" | grep -q '^cpostgres$'; then
    fail "A host PostgreSQL already listens on DB_HOST_PORT=$db_port. Set DB_HOST_PORT and the DB_URL port to a free port in this service's .env, then retry. Existing database volumes will be reused."
  fi
fi

command -v aws >/dev/null 2>&1 || fail 'Install AWS CLI v2 and authenticate your approved test identity.'
aws sts get-caller-identity --region "$aws_region" --no-cli-pager >/dev/null || fail 'AWS authentication failed. Renew your configured AWS session, then retry.'
if "$check_only"; then
  printf '%s prerequisites and local configuration passed. AWS resource permissions and sign-in still require runtime testing.\n' "$service"
  exit 0
fi

if [[ "$service" == client-management ]]; then
  curl --fail --silent --max-time 5 "$upstream/actuator/health/readiness" >/dev/null || fail 'Start User Management in another terminal and wait for its readiness endpoint before retrying.'
fi
if ! "$bootstrap" && command -v lsof >/dev/null 2>&1; then
  if lsof -nP -iTCP:"$server_port" -sTCP:LISTEN >/dev/null 2>&1; then
    fail 'Application port is already in use. Stop the existing process or change SERVER_PORT.'
  fi
fi

printf 'Starting %s PostgreSQL (existing data is preserved)...\n' "$service"
if ! docker compose --env-file .env -f compose.yml up -d --wait --wait-timeout 90 postgres; then
  fail 'Database startup failed. Run docker compose logs --tail=50 postgres in this service directory. Changing .env does not change an initialized database password.'
fi

export SPRING_CONFIG_IMPORT='optional:file:.env[.properties]'
if "$bootstrap"; then
  printf 'Bootstrapping Root if absent. Existing Root is reused; no invitation is resent.\n'
  export SPRING_MAIN_WEB_APPLICATION_TYPE=none CRM_MAINTENANCE_COMMAND=bootstrap-root
  export IDENTITY_DISPATCHER_ENABLED=false AUDIT_DISPATCHER_ENABLED=false NOTIFICATION_DISPATCHER_ENABLED=false
  exec mvn --batch-mode --no-transfer-progress spring-boot:run
fi
printf 'Starting %s on port %s. Ctrl+C stops Java; PostgreSQL data remains.\n' "$service" "$server_port"
if [[ "$service" == client-management ]]; then
  printf 'Audit dispatch is controlled by CRM_{AUDIT,ACCOUNT_AUDIT,TRANSACTION_READ_AUDIT,IMPORT_AUDIT}_DISPATCHER_ENABLED in .env.\n'
  exec mvn --batch-mode --no-transfer-progress spring-boot:run -Dspring-boot.run.profiles=local
else
  exec mvn --batch-mode --no-transfer-progress spring-boot:run
fi

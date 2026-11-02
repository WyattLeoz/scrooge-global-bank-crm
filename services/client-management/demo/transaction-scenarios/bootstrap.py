"""Explicit local bootstrap through the existing external source and Java import pipeline."""

import argparse
from datetime import datetime, timezone
import importlib.util
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import sys
import tempfile
import threading
from urllib.parse import urlparse
from uuid import UUID
import zipfile


PACK = Path(__file__).resolve().parent
SERVICE = PACK.parents[1]


def settings():
    values = {}
    for raw in (SERVICE / '.env').read_text().splitlines():
        line = raw.strip()
        if not line or line.startswith(('#', '!')):
            continue
        key, separator, value = line.partition('=')
        if not separator:
            raise ValueError('The service .env must contain plain KEY=value lines.')
        values[key.strip()] = value.strip()
    for key in ('DB_URL', 'DB_USERNAME', 'DB_PASSWORD'):
        values[key] = os.environ.get(key, values.get(key, ''))
        if not values[key]:
            raise ValueError(f'{key} must be configured in the service .env or environment.')
    return values


def java_home():
    candidates = [os.environ.get('JAVA_HOME')]
    binary = shutil.which('java')
    if binary:
        candidates.append(str(Path(binary).resolve().parents[1]))
    if sys.platform == 'darwin':
        found = subprocess.run(['/usr/libexec/java_home', '-v', '25'], capture_output=True, text=True)
        if found.returncode == 0:
            candidates.append(found.stdout.strip())
        candidates.extend([
            '/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home',
            '/usr/local/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home',
        ])
    for candidate in candidates:
        if candidate and (Path(candidate) / 'bin/java').is_file():
            result = subprocess.run([str(Path(candidate) / 'bin/java'), '-version'], capture_output=True, text=True)
            if re.search(r'version "25(?:\.|\")', result.stderr + result.stdout):
                return candidate
    raise ValueError('Install JDK 25 or set JAVA_HOME to its installation directory.')


def query(values, sql):
    url = urlparse(values['DB_URL'].removeprefix('jdbc:'))
    if url.scheme != 'postgresql' or url.hostname not in ('localhost', '127.0.0.1', '::1'):
        raise ValueError('Dummy bootstrap is restricted to a PostgreSQL database on localhost.')
    if url.username or url.password or url.query or url.fragment:
        raise ValueError('Use a plain local JDBC URL and separate DB_USERNAME/DB_PASSWORD settings.')
    env = os.environ.copy()
    env.update(PGPASSWORD=values['DB_PASSWORD'], PGCONNECT_TIMEOUT='5',
               PGOPTIONS='-c default_transaction_read_only=on')
    result = subprocess.run([
        'psql', '-X', '-A', '-t', '-h', url.hostname, '-p', str(url.port or 5432),
        '-U', values['DB_USERNAME'], '-d', url.path.lstrip('/'), '-v', 'ON_ERROR_STOP=1',
    ], input=sql, env=env, text=True, capture_output=True)
    if result.returncode:
        raise ValueError('Could not read the local database. Start PostgreSQL and apply the existing service migrations first.')
    return json.loads(result.stdout)


def choose_account(values, requested):
    accounts = query(values, """
        SELECT COALESCE(json_agg(t), '[]'::json) FROM (
            SELECT a.account_id, a.client_id, a.legal_entity_id, a.created_at
            FROM client_management.bank_account a
            JOIN client_management.client c ON c.client_id = a.client_id
                AND c.legal_entity_id = a.legal_entity_id
            WHERE a.deleted_at IS NULL AND c.deleted_at IS NULL
                AND a.currency = 'SGD' AND lower(a.account_status) = 'active'
                AND c.verification_status = 'APPROVED' AND c.lifecycle = 'ACTIVE'
            ORDER BY a.created_at, a.account_id
        ) t;
    """)
    if requested:
        accounts = [a for a in accounts if a['account_id'] == requested]
    if not accounts:
        raise ValueError('Create and verify a local client, then open an active SGD account before bootstrapping transactions.')
    if len(accounts) != 1:
        raise ValueError('Multiple eligible accounts exist. Choose one using --account-id UUID. Eligible IDs: '
                         + ', '.join(a['account_id'] for a in accounts))
    return accounts[0]


def run_checked(command, env, values):
    result = subprocess.run(command, cwd=SERVICE, env=env, text=True, capture_output=True)
    if result.returncode:
        output = result.stdout + result.stderr
        for key, value in values.items():
            if value and any(word in key.upper() for word in ('PASSWORD', 'SECRET', 'TOKEN')):
                output = output.replace(value, '<REDACTED>')
        print(output[-8000:], file=sys.stderr)
        raise ValueError('Bootstrap command failed; see the redacted output above.')
    for line in result.stdout.splitlines():
        if line.startswith('BOOTSTRAP '):
            print(line)


def main():
    parser = argparse.ArgumentParser(description='Import 12 synthetic transactions into an existing local account.')
    parser.add_argument('--account-id', type=lambda value: str(UUID(value)), help='Required when multiple eligible accounts exist.')
    parser.add_argument('--check', action='store_true', help='Check prerequisites and target account without building or writing data.')
    args = parser.parse_args()
    for command in ('psql', 'mvn'):
        if not shutil.which(command):
            raise ValueError(f'Install {command} and put it on PATH.')
    values = settings()
    home = java_home()
    account = choose_account(values, args.account_id)
    source = 'DUMMY-BOOTSTRAP-' + account['account_id']
    print(f"Target client: {account['client_id']}\nTarget account: {account['account_id']}\nSource: {source}", flush=True)
    if args.check:
        print('Prerequisites passed. No data changed.')
        return

    env = os.environ.copy()
    env.update(JAVA_HOME=home, PATH=str(Path(home) / 'bin') + os.pathsep + env.get('PATH', ''))
    print('Building Client Management with Java 25...', flush=True)
    run_checked(['mvn', '-q', '-DskipTests', 'package'], env, values)
    jars = list((SERVICE / 'target').glob('client-management-*.jar'))
    if len(jars) != 1:
        raise ValueError('Expected one packaged Client Management JAR in target/.')

    payload = json.loads((PACK / '01-successful.json').read_text())
    # Stable timestamps derived from the account make repeated runs exact replays.
    timestamp = datetime.fromisoformat(account['created_at']).astimezone(timezone.utc).isoformat().replace('+00:00', 'Z')
    for item in payload['items']:
        item.update(clientId=account['client_id'], accountId=account['account_id'],
                    legalEntityId=account['legal_entity_id'], occurredAt=timestamp, sourceUpdatedAt=timestamp)

    spec = importlib.util.spec_from_file_location('dummy_banking_source', SERVICE / 'simulator/server.py')
    simulator = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(simulator)
    simulator.PAGES = [{'items': payload['items']}]
    client_id, secret = 'dummy-bootstrap', secrets.token_urlsafe(32)
    server = simulator.Simulator(('127.0.0.1', 0), client_id, secret)
    worker = threading.Thread(target=server.serve_forever, daemon=True)
    worker.start()
    try:
        endpoint = f'http://127.0.0.1:{server.server_port}'
        # Supply only the headless importer's configuration. No service .env is modified.
        env.update({
            'SPRING_DATASOURCE_URL': values['DB_URL'],
            'SPRING_DATASOURCE_USERNAME': values['DB_USERNAME'],
            'SPRING_DATASOURCE_PASSWORD': values['DB_PASSWORD'],
            'CRM_CORE_BANKING_BASE_URL': endpoint,
            'CRM_CORE_BANKING_TOKEN_URI': endpoint + '/oauth/token',
            'CRM_CORE_BANKING_SOURCE_SYSTEM': source,
            'CRM_LEGAL_ENTITY_ID': account['legal_entity_id'],
            'CRM_CORE_BANKING_PAGE_SIZE': '20',
            'CRM_CORE_BANKING_MAX_PAGES_PER_RUN': '5',
            'CRM_CORE_BANKING_CLIENT_ID': client_id,
            'CRM_CORE_BANKING_CLIENT_SECRET': secret,
        })
        values['BOOTSTRAP_SECRET'] = secret
        with tempfile.TemporaryDirectory(prefix='crm-dummy-transactions-') as temporary:
            libs = Path(temporary) / 'lib'
            libs.mkdir()
            with zipfile.ZipFile(jars[0]) as jar:
                for name in jar.namelist():
                    if name.startswith('BOOT-INF/lib/') and name.endswith('.jar'):
                        (libs / Path(name).name).write_bytes(jar.read(name))
            classpath = str(SERVICE / 'target/classes') + os.pathsep + str(libs / '*')
            run_checked([str(Path(home) / 'bin/java'), '-cp', classpath,
                         str(PACK / 'ImportDummyTransactions.java')], env, values)
    finally:
        server.shutdown()
        server.server_close()
        worker.join()

    # The source is generated from a UUID above, not arbitrary SQL input.
    counts = query(values, f"""
        SELECT COALESCE(json_agg(t), '[]'::json) FROM (
            SELECT type, status, count(*) AS count
            FROM client_management.bank_transaction WHERE source_system = '{source}'
            GROUP BY type, status ORDER BY type, status
        ) t;
    """)
    if len(counts) != 6 or any(row['count'] != 2 for row in counts):
        raise ValueError('Import completed, but verification did not find two transactions for each type/status pair.')
    print('Verified 12 dummy transactions (2 per type/status pair). Re-running preserves the same rows and CRM IDs.')
    print('Open this client in the app and select Transactions. Import audit evidence was recorded by the normal pipeline.')


if __name__ == '__main__':
    try:
        main()
    except (ValueError, OSError) as error:
        print(f'Error: {error}', file=sys.stderr)
        sys.exit(1)

"""Disposable PostgreSQL integration test; never pointed at AWS."""
import argparse
import json
import os
import subprocess

import psycopg
from psycopg import sql
import provision
import seed_demo


class LocalSecrets:
    def __init__(self):
        self.values = {}

    def describe_secret(self, *, SecretId):
        return {"VersionIdsToStages": {"local": ["AWSCURRENT"]}} if SecretId in self.values else {}

    def put_secret_value(self, *, SecretId, SecretString):
        self.values[SecretId] = json.loads(SecretString)


# Mirrors local.implemented in terraform/environments/dev/locals.tf.
SCHEMAS = {
    'engagement-outreach': 'engagement_outreach',
    'user-management': 'user_management',
    'client-management': 'client_management',
    'client-request-case-management': 'client_request',
}


def use_rds_like_admin():
    """Provision as Aurora does: an administrator with CREATEROLE and CREATEDB that is not a superuser."""
    with psycopg.connect(host=os.environ['DB_HOST'], port=os.environ.get('PGPORT', '5432'), dbname='postgres',
                         user=os.environ['ADMIN_USERNAME'], password=os.environ['ADMIN_PASSWORD'],
                         sslmode='disable', autocommit=True) as connection:
        if not connection.execute("SELECT 1 FROM pg_roles WHERE rolname = 'provision_admin'").fetchone():
            connection.execute(sql.SQL('CREATE ROLE provision_admin LOGIN CREATEROLE CREATEDB PASSWORD {}').format(
                sql.Literal(os.environ['ADMIN_PASSWORD'])))
    os.environ['ADMIN_USERNAME'] = 'provision_admin'


def check(service):
    database = service.replace('-', '_')
    schema = SCHEMAS[service]
    store = LocalSecrets()
    config = dict(database=database, schema=schema, app_secret='app', migrator_secret='migrator')
    provision.provision_database(config, store)
    if service == 'client-management':
        provision.provision_importer(config, store)
    # Repeat provisioning exercises role membership and existing schema handling.
    provision.provision_database(config, store)
    image = f'crm-migration:{service}'
    subprocess.run(['docker', 'build', '-f', 'scripts/db/migration.Dockerfile',
                    '--build-arg', f'SERVICE={service}', '-t', image, '.'], check=True)
    env = dict(os.environ, FLYWAY_USER=store.values['migrator']['username'],
               FLYWAY_PASSWORD=store.values['migrator']['password'])
    url = f"jdbc:postgresql://{os.environ.get('FLYWAY_TEST_HOST', 'localhost')}:{os.environ.get('PGPORT', '5432')}/{database}"
    args = ['docker', 'run', '--rm', '--network', os.environ.get('FLYWAY_TEST_NETWORK', 'host'),
            '-e', f'FLYWAY_URL={url}', '-e', 'FLYWAY_USER', '-e', 'FLYWAY_PASSWORD',
            '-e', f'FLYWAY_DEFAULT_SCHEMA={schema}', '-e', f'FLYWAY_SCHEMAS={schema}',
            '-e', 'FLYWAY_IGNORE_MIGRATION_PATTERNS=*:pending', image]
    # The dev migration task runs exactly this on a fresh database, then again on every deploy.
    subprocess.run(args + ['validate', 'migrate'], env=env, check=True)
    subprocess.run(args + ['validate', 'migrate'], env=env, check=True)
    with psycopg.connect(host=os.environ['DB_HOST'], port=os.environ.get('PGPORT', '5432'),
                        dbname=database, user=store.values['app']['username'], password=store.values['app']['password'], sslmode='disable', autocommit=True) as connection:
        tables = connection.execute('SELECT tablename FROM pg_tables WHERE schemaname=%s AND tablename <> %s', (schema, 'flyway_schema_history')).fetchall()
        assert tables, 'No application tables were migrated'
        connection.execute(sql.SQL('SELECT * FROM {}.{} LIMIT 1').format(sql.Identifier(schema), sql.Identifier(tables[0][0])))
        if service == 'engagement-outreach':
            # Sync holds an advisory lock while another connection commits staging/publication.
            assert connection.execute('SELECT current_schema()').fetchone()[0] == schema
            assert connection.execute('SELECT pg_try_advisory_lock(1397637456)').fetchone()[0]
            assert connection.execute('SELECT pg_advisory_unlock(1397637456)').fetchone()[0]
            with connection.transaction():
                connection.execute("INSERT INTO snapshot_sync_run(run_id, request_key, legal_entity_id, caller_id, phase, created_at) VALUES ('00000000-0000-4000-8000-000000000001', '00000000-0000-4000-8000-000000000002', 'sg', 'test-only', 'CREATE', now())")
                connection.execute("UPDATE snapshot_sync_run SET phase='ABANDONED' WHERE caller_id='test-only'")
                connection.execute("DELETE FROM snapshot_sync_run WHERE caller_id='test-only'")
        for forbidden in (sql.SQL('CREATE TABLE {}.permission_probe(id int)').format(sql.Identifier(schema)),
                          sql.SQL('SELECT * FROM {}.flyway_schema_history').format(sql.Identifier(schema))):
            try:
                connection.execute(forbidden)
            except psycopg.errors.InsufficientPrivilege:
                continue
            raise AssertionError('Application login unexpectedly has migration privileges')
    if service == 'client-management':
        provision.provision_importer(config, store, 'importer')
        credential = store.values['importer'].copy()
        provision.provision_importer(config, store, 'importer')
        assert credential == store.values['importer'], 'Repeat Start rotated the independent importer password'
        with psycopg.connect(host=os.environ['DB_HOST'], port=os.environ.get('PGPORT', '5432'),
                            dbname=database, user=credential['username'], password=credential['password'],
                            sslmode='disable', autocommit=True) as connection:
            connection.execute('SELECT * FROM client_management.bank_transaction LIMIT 1')
            for statement in ('CREATE TABLE client_management.importer_probe(id int)',
                              'SELECT * FROM client_management.flyway_schema_history',
                              'DELETE FROM client_management.import_checkpoint WHERE false'):
                try:
                    connection.execute(statement)
                except psycopg.errors.InsufficientPrivilege:
                    continue
                raise AssertionError('Importer login unexpectedly has destructive or migration privileges')
    if service == 'client-management':
        check_demo_seed(database, store)
    if service == 'client-request-case-management':
        check_demo_cases(database, store)
    print(f'Passed fresh/repeated migration and application role isolation: {service}', flush=True)


def check_demo_seed(database, store):
    """The dev demo seed runs as the administrator, as in dev, and must satisfy every table rule."""
    from datetime import datetime, timezone
    agents = ['3f2b8c1e-7a44-4c1d-9e0f-1a2b3c4d5e6f', '9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d']
    now = datetime.now(timezone.utc)
    with seed_demo.connect(database) as connection:
        assert seed_demo.seed(connection, agents, 'sg', now) == 2, 'Demo seed did not seed both Agents'
        counts = [connection.execute(f'SELECT count(*) FROM client_management.{table}').fetchone()[0]
                  for table in ('client', 'bank_account', 'bank_transaction')]
        assert seed_demo.seed(connection, agents, 'sg', now) == 0, 'Repeat demo seed seeded again'
        assert counts == [connection.execute(f'SELECT count(*) FROM client_management.{table}').fetchone()[0]
                          for table in ('client', 'bank_account', 'bank_transaction')], 'Repeat demo seed added rows'
    with psycopg.connect(host=os.environ['DB_HOST'], port=os.environ.get('PGPORT', '5432'), dbname=database,
                         user=store.values['app']['username'], password=store.values['app']['password'],
                         sslmode='disable', autocommit=True) as connection:
        visible = connection.execute('SELECT count(*) FROM client_management.bank_transaction WHERE source_system = %s',
                                     (seed_demo.SOURCE_SYSTEM,)).fetchone()[0]
        assert visible > 100, 'The application login cannot read the demo transactions'
    print(f'Passed demo seed: {counts[0]} clients, {counts[1]} accounts, {counts[2]} transactions', flush=True)



def check_demo_cases(database, store):
    """Demo cases land as the case service would create them, once, and only for signed-in Agents."""
    from datetime import datetime, timezone
    agents = [('3f2b8c1e-7a44-4c1d-9e0f-1a2b3c4d5e6f', 'cognito-subject-1'), ('9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d', None)]
    now = datetime.now(timezone.utc)
    with seed_demo.connect(database) as connection:
        created = seed_demo.seed_cases(connection, agents, now)
        assert created == len(seed_demo.CASES), f'Expected {len(seed_demo.CASES)} demo cases, got {created}'
        assert seed_demo.seed_cases(connection, agents, now) == 0, 'Repeat demo seed created cases again'
        requirements = connection.execute('SELECT count(*) FROM client_request.case_requirement').fetchone()[0]
        assert requirements == sum(len(seed_demo.REQUIREMENTS[c[2]]) for c in seed_demo.CASES), 'Checklists missing'
        linked = connection.execute('SELECT DISTINCT assigned_user_id::text FROM client_request.request_case').fetchall()
        assert linked == [(agents[0][0],)], f'Demo cases must record the Agent\'s user id: {linked}'
        connection.execute("UPDATE client_request.request_case SET assigned_user_id = NULL")
        assert seed_demo.link_case_users(connection, agents) == created, 'Older cases were not linked'
        assert seed_demo.link_case_users(connection, agents) == 0, 'Repeat link changed linked cases'
    with psycopg.connect(host=os.environ['DB_HOST'], port=os.environ.get('PGPORT', '5432'), dbname=database,
                         user=store.values['app']['username'], password=store.values['app']['password'],
                         sslmode='disable', autocommit=True) as connection:
        owners = connection.execute('SELECT DISTINCT assigned_agent_id FROM client_request.request_case').fetchall()
        assert owners == [('cognito-subject-1',)], f'Cases must belong to the signed-in Agent only: {owners}'
    print(f'Passed demo cases: {created} cases, {requirements} checklist items', flush=True)

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--service', choices=list(SCHEMAS))
    args = parser.parse_args()
    os.environ.setdefault('DB_HOST', 'localhost')
    os.environ.setdefault('ADMIN_USERNAME', 'postgres')
    os.environ.setdefault('ADMIN_PASSWORD', 'ci-only-password')
    os.environ['DB_SSLMODE'] = 'disable'
    use_rds_like_admin()
    for service in [args.service] if args.service else list(SCHEMAS):
        check(service)

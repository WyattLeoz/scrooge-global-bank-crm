"""Disposable PostgreSQL integration test; never pointed at AWS."""
import argparse
import json
import os
import subprocess

import psycopg
from psycopg import sql
import provision


class LocalSecrets:
    def __init__(self):
        self.values = {}

    def put_secret_value(self, *, SecretId, SecretString):
        self.values[SecretId] = json.loads(SecretString)


def check(service):
    database = service.replace('-', '_')
    schema = database if service in ('user-management', 'client-management') else 'public'
    store = LocalSecrets()
    config = dict(database=database, schema=schema, app_secret='app', migrator_secret='migrator')
    provision.provision_database(config, store)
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
            '-e', f'FLYWAY_DEFAULT_SCHEMA={schema}', '-e', f'FLYWAY_SCHEMAS={schema}', image]
    subprocess.run(args + ['migrate'], env=env, check=True)
    subprocess.run(args + ['validate', 'migrate'], env=env, check=True)
    with psycopg.connect(host=os.environ['DB_HOST'], port=os.environ.get('PGPORT', '5432'),
                        dbname=database, user=store.values['app']['username'], password=store.values['app']['password'], sslmode='disable', autocommit=True) as connection:
        tables = connection.execute('SELECT tablename FROM pg_tables WHERE schemaname=%s AND tablename <> %s', (schema, 'flyway_schema_history')).fetchall()
        assert tables, 'No application tables were migrated'
        connection.execute(sql.SQL('SELECT * FROM {}.{} LIMIT 1').format(sql.Identifier(schema), sql.Identifier(tables[0][0])))
        for forbidden in (sql.SQL('CREATE TABLE {}.permission_probe(id int)').format(sql.Identifier(schema)),
                          sql.SQL('SELECT * FROM {}.flyway_schema_history').format(sql.Identifier(schema))):
            try:
                connection.execute(forbidden)
            except psycopg.errors.InsufficientPrivilege:
                continue
            raise AssertionError('Application login unexpectedly has migration privileges')
    print(f'Passed fresh/repeated migration and application role isolation: {service}', flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--service', choices=['user-management', 'client-management', 'meeting-copilot', 'document-verification'])
    args = parser.parse_args()
    os.environ.setdefault('DB_HOST', 'localhost')
    os.environ.setdefault('ADMIN_USERNAME', 'postgres')
    os.environ.setdefault('ADMIN_PASSWORD', 'ci-only-password')
    os.environ['DB_SSLMODE'] = 'disable'
    for service in [args.service] if args.service else ['user-management', 'client-management', 'meeting-copilot', 'document-verification']:
        check(service)

"""ECS-only setup. Explicit Start stops workloads before rotating DB logins.

Ordinary deployments do not invoke this task. ECS injects the admin credentials.
"""
import base64
import json
import os
import secrets
import sys

import boto3
import psycopg
from psycopg import sql


def connect(database):
    return psycopg.connect(host=os.environ["DB_HOST"], port=os.environ.get("PGPORT", "5432"), dbname=database,
        user=os.environ["ADMIN_USERNAME"], password=os.environ["ADMIN_PASSWORD"],
        sslmode=os.environ.get("DB_SSLMODE", "require"), connect_timeout=15, autocommit=True)


def provision_database(config, secret_store):
    database, schema = config["database"], config["schema"]
    credentials = {}
    with connect("postgres") as connection:
        for kind in ("migrator", "app"):
            role, password = f"{database}_{kind}", secrets.token_urlsafe(48)
            if not connection.execute("SELECT 1 FROM pg_roles WHERE rolname = %s", (role,)).fetchone():
                connection.execute(sql.SQL("CREATE ROLE {} LOGIN").format(sql.Identifier(role)))
            # Only a superuser may name SUPERUSER or REPLICATION in ALTER ROLE, even to
            # switch them off, and the Aurora administrator is not one. A role it
            # created can never hold either, which the check below confirms.
            connection.execute(sql.SQL("ALTER ROLE {} PASSWORD {} NOCREATEDB NOCREATEROLE").format(sql.Identifier(role), sql.Literal(password)))
            if connection.execute("SELECT rolsuper OR rolreplication OR rolbypassrls FROM pg_roles WHERE rolname = %s", (role,)).fetchone()[0]:
                raise RuntimeError(f"{role} holds a privileged attribute")
            credentials[kind] = {"username": role, "password": password}
            # RDS administrators are not PostgreSQL superusers. Ownership changes
            # require membership in the target role, including on repeat Start.
            connection.execute(sql.SQL("GRANT {} TO {}").format(
                sql.Identifier(role), sql.Identifier(os.environ["ADMIN_USERNAME"])))
        if not connection.execute("SELECT 1 FROM pg_database WHERE datname = %s", (database,)).fetchone():
            connection.execute(sql.SQL("CREATE DATABASE {} OWNER {}").format(sql.Identifier(database), sql.Identifier(credentials["migrator"]["username"])))
        connection.execute(sql.SQL("REVOKE ALL ON DATABASE {} FROM PUBLIC").format(sql.Identifier(database)))
        for credential in credentials.values():
            connection.execute(sql.SQL("GRANT CONNECT ON DATABASE {} TO {}").format(sql.Identifier(database), sql.Identifier(credential["username"])))
    migrator, app = credentials["migrator"]["username"], credentials["app"]["username"]
    with connect(database) as connection:
        connection.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC")
        connection.execute(sql.SQL("CREATE SCHEMA IF NOT EXISTS {} AUTHORIZATION {}").format(sql.Identifier(schema), sql.Identifier(migrator)))
        connection.execute(sql.SQL("ALTER SCHEMA {} OWNER TO {}").format(sql.Identifier(schema), sql.Identifier(migrator)))
        connection.execute(sql.SQL("REVOKE ALL ON SCHEMA {} FROM PUBLIC").format(sql.Identifier(schema)))
        connection.execute(sql.SQL("GRANT USAGE ON SCHEMA {} TO {}").format(sql.Identifier(schema), sql.Identifier(app)))
        for role in (app, migrator):
            connection.execute(sql.SQL("ALTER ROLE {} IN DATABASE {} SET search_path TO {}").format(sql.Identifier(role), sql.Identifier(database), sql.Identifier(schema)))
        connection.execute(sql.SQL("ALTER DEFAULT PRIVILEGES FOR ROLE {} IN SCHEMA {} GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO {}").format(sql.Identifier(migrator), sql.Identifier(schema), sql.Identifier(app)))
        connection.execute(sql.SQL("ALTER DEFAULT PRIVILEGES FOR ROLE {} IN SCHEMA {} GRANT USAGE, SELECT ON SEQUENCES TO {}").format(sql.Identifier(migrator), sql.Identifier(schema), sql.Identifier(app)))
    for kind, credential in credentials.items():
        secret_store.put_secret_value(SecretId=config[f"{kind}_secret"], SecretString=json.dumps(credential))
    print(f"Provisioned {database}", flush=True)



def provision_importer(config, secret_store, secret_arn=""):
    """Ensure V12's grantee exists; enable login only for the separately configured Lambda."""
    role = "crm_client_importer"
    with connect("postgres") as connection:
        if not connection.execute("SELECT 1 FROM pg_roles WHERE rolname = %s", (role,)).fetchone():
            connection.execute(sql.SQL("CREATE ROLE {} NOLOGIN NOCREATEDB NOCREATEROLE NOINHERIT").format(sql.Identifier(role)))
        if connection.execute("SELECT rolsuper OR rolreplication OR rolbypassrls FROM pg_roles WHERE rolname = %s", (role,)).fetchone()[0]:
            raise RuntimeError("Importer role holds a privileged attribute")
        if not secret_arn:
            return
        connection.execute(sql.SQL("GRANT CONNECT ON DATABASE {} TO {}").format(sql.Identifier(config["database"]), sql.Identifier(role)))
        # Explicit Start rotates app roles. Keep the independent importer password stable on retries.
        metadata = secret_store.describe_secret(SecretId=secret_arn)
        if any("AWSCURRENT" in stages for stages in metadata.get("VersionIdsToStages", {}).values()):
            return
        password = secrets.token_urlsafe(48)
        connection.execute(sql.SQL("ALTER ROLE {} PASSWORD {} LOGIN NOCREATEDB NOCREATEROLE").format(sql.Identifier(role), sql.Literal(password)))
        secret_store.put_secret_value(SecretId=secret_arn, SecretString=json.dumps({"username": role, "password": password}))


# Random 256-bit keys, stored base64-encoded, which is how the services decode them (Client Management's
# CRM_CRYPTO_SECRET_KEY and CRM_NRIC_INDEX_KEY alike). Terraform's local.generated_runtime_keys lists the
# same names, so the runtime-keys task may write them.
RANDOM_KEYS = ("client-crypto", "client-nric-index", "case-crypto", "verification", "outreach-audit")


def ensure_random_keys(secret_store, runtime):
    """Make each random key that has no value yet; never change one that has. Returns the names made."""
    made = []
    for name in RANDOM_KEYS:
        if name not in runtime:
            continue
        metadata = secret_store.describe_secret(SecretId=runtime[name])
        if not any("AWSCURRENT" in stages for stages in metadata.get("VersionIdsToStages", {}).values()):
            secret_store.put_secret_value(SecretId=runtime[name], SecretString=base64.b64encode(secrets.token_bytes(32)).decode())
            made.append(name)
    return made


def provision_runtime(secret_store, cognito, runtime, machine_clients, pool_id):
    """Keep existing credentials/keys stable on repeated setup; never return their values."""
    for name, client_id in machine_clients.items():
        metadata = secret_store.describe_secret(SecretId=runtime[name])
        if any("AWSCURRENT" in stages for stages in metadata.get("VersionIdsToStages", {}).values()):
            continue
        client = cognito.describe_user_pool_client(UserPoolId=pool_id, ClientId=client_id)["UserPoolClient"]
        secret_store.put_secret_value(SecretId=runtime[name], SecretString=json.dumps({"client_secret": client["ClientSecret"]}))
    ensure_random_keys(secret_store, runtime)
    # The notetaker's tokens, present only while it is on. Hex, since Vexa passes them through its
    # process manager, which reads % in a value as a format.
    for name in ("notetaker-transcription", "vexa-admin"):
        if name not in runtime:
            continue
        metadata = secret_store.describe_secret(SecretId=runtime[name])
        if not any("AWSCURRENT" in stages for stages in metadata.get("VersionIdsToStages", {}).values()):
            secret_store.put_secret_value(SecretId=runtime[name], SecretString=secrets.token_hex(32))


def main():
    session = boto3.Session(region_name=os.environ["AWS_REGION"])
    secret_store, cognito = session.client("secretsmanager"), session.client("cognito-idp")
    try:
        for name, config in json.loads(os.environ["DATABASES"]).items():
            provision_database(config, secret_store)
            if name == "client-management":
                provision_importer(config, secret_store, os.environ.get("IMPORTER_DB_SECRET_ARN", ""))
        runtime = json.loads(os.environ["RUNTIME_SECRETS"])
        provision_runtime(secret_store, cognito, runtime, json.loads(os.environ["MACHINE_CLIENTS"]), os.environ["USER_POOL_ID"])
        return 0
    except Exception as error:
        # SQL errors can include password literals. Never print their text.
        print(f"Database setup failed ({type(error).__name__}); no credentials were logged.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())

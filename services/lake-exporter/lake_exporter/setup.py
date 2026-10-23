"""The exporter's read-only login and token key, made after every migration run.

Column grants need the tables to exist, so this runs after migrations (on start, deploy and resume),
not with database provisioning. It is idempotent: the login's password is whatever its secret holds,
set again on every run, so a recreated database and a kept secret always agree. The token key is made
once and never changed, because changing it changes every token in the lake.
"""
import json
import secrets

import psycopg
from psycopg import sql

from .tables import READER_ROLE, grants_sql


def ensure_reader(connect_admin, password, role=READER_ROLE):
    """Create or update the login and grant it exactly the exported columns in each database.

    `connect_admin(database)` returns an autocommit connection as an administrator that can create roles
    and is a member of each service's owning role, as dev's Aurora administrator is.
    """
    with connect_admin("postgres") as connection:
        if not connection.execute("SELECT 1 FROM pg_roles WHERE rolname = %s", (role,)).fetchone():
            connection.execute(sql.SQL("CREATE ROLE {} LOGIN").format(sql.Identifier(role)))
        connection.execute(sql.SQL("ALTER ROLE {} LOGIN PASSWORD {} NOCREATEDB NOCREATEROLE").format(
            sql.Identifier(role), sql.Literal(password)))
        if connection.execute("SELECT rolsuper OR rolreplication OR rolbypassrls FROM pg_roles WHERE rolname = %s",
                              (role,)).fetchone()[0]:
            raise RuntimeError(f"{role} holds a privileged attribute")
    for database, statements in grants_sql(role).items():
        with connect_admin(database) as connection:
            for statement in statements:
                connection.execute(statement)


def _current(client, arn):
    """The secret's value, or None if it has never been set. Never logged."""
    metadata = client.describe_secret(SecretId=arn)
    if not any("AWSCURRENT" in stages for stages in metadata.get("VersionIdsToStages", {}).values()):
        return None
    return json.loads(client.get_secret_value(SecretId=arn)["SecretString"])


def ensure_secrets(client, reader_arn, token_key_arn):
    """Returns the reader password, making it and the token key on first run."""
    if _current(client, token_key_arn) is None:
        client.put_secret_value(SecretId=token_key_arn, SecretString=json.dumps({"key": secrets.token_urlsafe(48)}))
    reader = _current(client, reader_arn)
    if reader is None:
        reader = {"username": READER_ROLE, "password": secrets.token_urlsafe(48)}
        client.put_secret_value(SecretId=reader_arn, SecretString=json.dumps(reader))
    return reader["password"]


def run(env):
    import boto3

    client = boto3.client("secretsmanager", region_name=env.get("AWS_REGION"))
    password = ensure_secrets(client, env["LAKE_READER_SECRET_ARN"], env["LAKE_TOKEN_KEY_SECRET_ARN"])

    def connect_admin(database):
        return psycopg.connect(host=env["DB_HOST"], port=env.get("PGPORT", "5432"), dbname=database,
                               user=env["ADMIN_USERNAME"], password=env["ADMIN_PASSWORD"],
                               sslmode=env.get("DB_SSLMODE", "require"), connect_timeout=15, autocommit=True)

    ensure_reader(connect_admin, password)

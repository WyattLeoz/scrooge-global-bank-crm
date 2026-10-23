"""One export run: read each source table with the read-only login, tokenise, write to the lake."""
from datetime import datetime, timezone

import psycopg
from psycopg.rows import dict_row

from . import lake
from .pseudonym import Pseudonymizer, withhold_small_groups

MIN_GROUP = 5
from .tables import TABLES, Context


def connect(database, env, prefix="LAKE_DB"):
    """Read-only and in UTC, whatever the login's defaults."""
    return psycopg.connect(
        host=env[f"{prefix}_HOST"], port=env.get(f"{prefix}_PORT", "5432"), dbname=database,
        user=env[f"{prefix}_USER"], password=env[f"{prefix}_PASSWORD"], sslmode=env.get(f"{prefix}_SSLMODE", "require"),
        connect_timeout=15, row_factory=dict_row, options="-c default_transaction_read_only=on -c TimeZone=UTC")


def read_sources(env):
    """Raw rows per lake table, one connection per database."""
    raw = {}
    for database in dict.fromkeys(table.database for table in TABLES):
        with connect(database, env) as connection:
            for table in TABLES:
                if table.database == database:
                    raw[table.name] = connection.execute(table.sql).fetchall()
    return raw


def transform(raw, key, today, min_group=MIN_GROUP):
    tokens = Pseudonymizer(key)
    agent_ids = {str(row["cognito_sub"]): str(row["id"]) for row in raw["agents"] if row["cognito_sub"]}
    context = Context(tokens, agent_ids, today)
    rows = {table.name: [table.transform(row, context) for row in raw[table.name]] for table in TABLES}
    withhold_small_groups(rows["clients"], min_group)
    return rows


def run(env, now=None):
    now = now or datetime.now(timezone.utc)
    rows = transform(read_sources(env), env["LAKE_TOKEN_KEY"], now.date(), int(env.get("LAKE_MIN_GROUP", MIN_GROUP)))
    catalog = lake.open_catalog(env)
    written = [lake.write(catalog, table.name, table.schema, rows[table.name]) for table in TABLES]
    lake.record_run(catalog, written, now)
    return written

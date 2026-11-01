"""One export run: read each source table with the read-only login, tokenise, write to the lake.

The big tables are read in full once a day (LAKE_FULL_REFRESH_HOURS, default 24) and otherwise only for
rows changed since the last run began, less a few minutes in case a write was still in flight, which are
merged in by key. The daily full read also removes rows deleted at the source, which a changed-rows read
cannot see. A table whose definition gained a column is read in full at once.
"""
from dataclasses import replace
from datetime import datetime, timedelta, timezone

import psycopg
from psycopg.rows import dict_row

from . import lake
from .pseudonym import Pseudonymizer, withhold_small_groups

from .tables import TABLES, Context

MIN_GROUP = 5
OVERLAP = timedelta(minutes=10)


def connect(database, env, prefix="LAKE_DB"):
    """Read-only and in UTC, whatever the login's defaults."""
    return psycopg.connect(
        host=env[f"{prefix}_HOST"], port=env.get(f"{prefix}_PORT", "5432"), dbname=database,
        user=env[f"{prefix}_USER"], password=env[f"{prefix}_PASSWORD"], sslmode=env.get(f"{prefix}_SSLMODE", "require"),
        connect_timeout=15, row_factory=dict_row, options="-c default_transaction_read_only=on -c TimeZone=UTC")


def plan(catalog, now, full_every):
    """Per table, the time to read changes from, or None to read it whole."""
    last = lake.last_runs(catalog)
    since = {}
    for table in TABLES:
        state = last.get(table.name, {})
        whole = (not table.changed or "read_until" not in state or "full_at" not in state
                 or now - state["full_at"] >= full_every or lake.missing_columns(catalog, table.name, table.schema))
        since[table.name] = None if whole else state["read_until"] - OVERLAP
    return since


def read_sources(env, since=None):
    """Raw rows per lake table, one connection per database, and each database's time when reading began.
    `since` maps a table to the time to read changes from; a table missing from it is read whole."""
    since = since or {}
    raw, began = {}, {}
    for database in dict.fromkeys(table.database for table in TABLES):
        with connect(database, env) as connection:
            started = connection.execute("SELECT clock_timestamp() AS now").fetchone()["now"]
            for table in TABLES:
                if table.database == database:
                    began[table.name] = started
                    if since.get(table.name) is None:
                        raw[table.name] = connection.execute(table.sql).fetchall()
                    else:
                        raw[table.name] = connection.execute(table.changed, {"since": since[table.name]}).fetchall()
    return raw, began


def transform(raw, key, today, min_group=MIN_GROUP):
    tokens = Pseudonymizer(key)
    agent_ids = {str(row["cognito_sub"]): str(row["id"]) for row in raw["agents"] if row["cognito_sub"]}
    context = Context(tokens, agent_ids, today)
    rows = {table.name: [table.transform(row, context) for row in raw[table.name]] for table in TABLES}
    withhold_small_groups(rows["clients"], min_group)
    return rows


def run(env, now=None, read=read_sources):
    now = now or datetime.now(timezone.utc)
    catalog = lake.open_catalog(env)
    since = plan(catalog, now, timedelta(hours=float(env.get("LAKE_FULL_REFRESH_HOURS", "24"))))
    raw, began = read(env, since)
    rows = transform(raw, env["LAKE_TOKEN_KEY"], now.date(), int(env.get("LAKE_MIN_GROUP", MIN_GROUP)))
    written = []
    for table in TABLES:
        if since[table.name] is None:
            done = lake.write(catalog, table.name, table.schema, rows[table.name], table.key)
        else:
            done = lake.merge(catalog, table.name, table.schema, rows[table.name], table.key)
        written.append(replace(done, full=since[table.name] is None, read_until=began[table.name]))
    lake.record_run(catalog, written, now)
    return written

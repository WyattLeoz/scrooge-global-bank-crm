"""One export run: read each source table with the read-only login, tokenise, write to the lake.

The big tables are read in full once a day (LAKE_FULL_REFRESH_HOURS, default 24) and otherwise only for
rows changed since the last run began, less a few minutes in case a write was still in flight, which are
merged in by key. The daily full read also removes rows deleted at the source, which a changed-rows read
cannot see. A table whose definition gained a column is read in full at once.
"""
import time
from dataclasses import replace
from datetime import datetime, timedelta, timezone

import psycopg
from psycopg.rows import dict_row

from . import audit, lake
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


def forgotten(raw, key):
    """The tokens of clients deleted at the source. Clients are read whole every run, so this is every one."""
    tokens = Pseudonymizer(key)
    return {tokens.token("client", row["client_id"]) for row in raw["clients"] if row["deleted_at"] is not None}


def transform(raw, key, today, min_group=MIN_GROUP):
    """Lake rows per table. A client deleted at the source is left out, and with it their accounts and transactions;
    their cases stay, with no client, as the case service still has them."""
    tokens = Pseudonymizer(key)
    agent_ids = {str(row["cognito_sub"]): str(row["id"]) for row in raw["agents"] if row["cognito_sub"]}
    context = Context(tokens, agent_ids, today)
    gone = forgotten(raw, key)
    rows = {table.name: [table.transform(row, context) for row in raw[table.name]] for table in TABLES}
    for table in TABLES:
        if table.name == "cases":
            rows["cases"] = [unlink(row, gone) for row in rows["cases"]]
        elif "client" in table.schema.names:  # the clients themselves, their accounts and transactions
            rows[table.name] = [row for row in rows[table.name] if row["client"] not in gone]
    withhold_small_groups(rows["clients"], min_group)
    return rows


def unlink(case, gone):
    return dict(case, client=None, client_linked=False) if case["client"] in gone else case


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
    # A run that read a table's changes only leaves the rows of a client deleted since in it: remove them now, not at
    # the next daily full read.
    gone = forgotten(raw, env["LAKE_TOKEN_KEY"])
    for table in TABLES:
        if since[table.name] is not None and "client" in table.schema.names and gone:
            lake.forget_clients(catalog, table.name, table.schema, gone, table.key, unlink=table.name == "cases")
    lake.record_run(catalog, written, now)
    return written


def audited_run(env, record=None, now=None, read=read_sources):
    """run(), then one LAKE_EXPORT_RUN in the central audit log by the system: how many tables were read, written and
    read whole, the rows read and the seconds taken, or the failure's type. Never a value from the data."""
    now = now or datetime.now(timezone.utc)
    record = record or audit.Audit(env)
    run_id = f"lake-export-{now:%Y%m%dT%H%M%SZ}"
    started = time.monotonic()
    try:
        written = run(env, now, read)
    except Exception as error:
        record.record("LAKE_EXPORT_RUN", audit.SYSTEM, run_id, "FAILED", audit.reason(error),
                      {"seconds": round(time.monotonic() - started)})
        raise
    record.record("LAKE_EXPORT_RUN", audit.SYSTEM, run_id, details={
        "tables": len(written), "tablesChanged": sum(w.changed for w in written), "fullReads": sum(w.full for w in written),
        "rows": sum(w.rows for w in written), "seconds": round(time.monotonic() - started)})
    return written

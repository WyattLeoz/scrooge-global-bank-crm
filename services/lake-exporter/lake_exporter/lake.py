"""The lake: Apache Iceberg tables in a catalog.

Locally the catalog is a SQLite file and the data a folder of Parquet files. On AWS it is an S3 Tables
table bucket (LAKE_TABLE_BUCKET_ARN), reached through its Iceberg REST endpoint with requests signed by
the task's own role, so no key is stored anywhere. LAKE_CATALOG_URI, LAKE_CATALOG_WAREHOUSE and
LAKE_CATALOG_TOKEN point it at any other Iceberg REST catalog. Every write is an Iceberg snapshot, so
earlier versions of a table stay queryable.
"""
import hashlib
import json
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path

import duckdb
import pyarrow as pa
from pyiceberg.catalog import load_catalog
from pyiceberg.catalog.sql import SqlCatalog
from pyiceberg.exceptions import NoSuchNamespaceError, NoSuchTableError

NAMESPACE = "crm"
CONTENT_HASH = "crm.content-sha256"
RUNS_TABLE = "export_runs"
RUNS_SCHEMA = pa.schema([
    pa.field("run_at", pa.timestamp("us", tz="UTC")), pa.field("table_name", pa.string()),
    pa.field("rows", pa.int64()), pa.field("changed", pa.bool_()),
    # Whether the whole table was read, and the source database's time when reading began: the next run
    # reads rows changed since then.
    pa.field("full_read", pa.bool_()), pa.field("read_until", pa.timestamp("us", tz="UTC")),
])


@dataclass(frozen=True)
class Written:
    table: str
    rows: int  # rows read this run: the whole table when full, else only the changed rows
    changed: bool
    full: bool = True
    read_until: datetime | None = None


def catalog_properties(env):
    """Connection settings for the S3 Tables Iceberg REST endpoint, as AWS documents them."""
    arn = env["LAKE_TABLE_BUCKET_ARN"]
    region = arn.split(":")[3]
    return {"type": "rest", "uri": f"https://s3tables.{region}.amazonaws.com/iceberg", "warehouse": arn,
            "rest.sigv4-enabled": "true", "rest.signing-name": "s3tables", "rest.signing-region": region,
            "s3.region": region}


def open_catalog(env):
    if env.get("LAKE_TABLE_BUCKET_ARN"):
        return load_catalog("lake", **catalog_properties(env))
    if env.get("LAKE_CATALOG_URI"):
        return load_catalog("lake", type="rest", uri=env["LAKE_CATALOG_URI"],
                            warehouse=env["LAKE_CATALOG_WAREHOUSE"], token=env["LAKE_CATALOG_TOKEN"])
    root = Path(env.get("LAKE_DIR", "lake-data")).resolve()
    (root / "warehouse").mkdir(parents=True, exist_ok=True)
    return SqlCatalog("lake", uri=f"sqlite:///{root / 'catalog.db'}", warehouse=f"file://{root / 'warehouse'}")


def content_hash(rows):
    """Rows arrive ordered by key, so the same content always hashes the same."""
    return hashlib.sha256(json.dumps(rows, sort_keys=True, default=str).encode()).hexdigest()


def _canonical(rows, schema, key):
    """Rows as the lake gives them back, in key order, so source rows and a scan of the table compare equal."""
    rows = pa.Table.from_pylist(rows, schema=schema).to_pylist()
    return sorted(rows, key=lambda row: tuple(str(row[column]) for column in key)) if key else rows


def write(catalog, name, schema, rows, key=()):
    """Replace the table's content, but only when it changed, so an idle 15 minutes, or a daily full read of a table
    the changed-rows merges already keep up to date, adds no snapshot."""
    catalog.create_namespace_if_not_exists(NAMESPACE)
    identifier = (NAMESPACE, name)
    digest = content_hash(_canonical(rows, schema, key))
    try:
        table = catalog.load_table(identifier)
    except NoSuchTableError:
        table = catalog.create_table(identifier, schema=schema)
    current = table.current_snapshot()
    # Kept in the snapshot's own summary rather than a table property: every Iceberg catalog stores it.
    recorded = current.summary.additional_properties.get(CONTENT_HASH) if current is not None and current.summary else None
    if recorded == digest:
        return Written(name, len(rows), False)
    # A merge's snapshot has no fingerprint, so compare with what the table holds now. Reading it once a day costs
    # less than writing it again.
    if current is not None and recorded is None and key and not missing_columns(catalog, name, schema):
        held = table.scan(selected_fields=tuple(schema.names)).to_arrow().select(schema.names).cast(schema).to_pylist()
        if content_hash(_canonical(held, schema, key)) == digest:
            return Written(name, len(rows), False)
    # A column added to the definition since the last run is added to the table; nothing is dropped.
    with table.update_schema() as update:
        update.union_by_name(schema)
    table = catalog.load_table(identifier)
    data = pa.Table.from_pylist(rows, schema=schema)
    summary = {CONTENT_HASH: digest}
    if table.current_snapshot() is None:
        table.append(data, snapshot_properties=summary)
    else:
        table.overwrite(data, snapshot_properties=summary)
    return Written(name, len(rows), True)


def merge(catalog, name, schema, rows, key):
    """Insert new rows and update changed ones, matched on `key`; rows not given are left as they are.
    Nothing is written when nothing differs."""
    table = catalog.load_table((NAMESPACE, name))
    if not rows:
        return Written(name, 0, False, full=False)
    result = table.upsert(pa.Table.from_pylist(rows, schema=schema), join_cols=list(key))
    return Written(name, len(rows), bool(result.rows_updated or result.rows_inserted), full=False)


def forget_clients(catalog, name, schema, clients, key, unlink=False):
    """Removes the rows of these client tokens from a table, or with `unlink` keeps them with no client. Nothing is
    written when no row has one. Returns how many rows changed."""
    from pyiceberg.expressions import In

    table = catalog.load_table((NAMESPACE, name))
    found = table.scan(row_filter=In("client", list(clients))).to_arrow()
    if not found.num_rows:
        return 0
    if unlink:
        kept = [dict(row, client=None, **({"client_linked": False} if "client_linked" in row else {}))
                for row in found.select(schema.names).cast(schema).to_pylist()]
        table.upsert(pa.Table.from_pylist(kept, schema=schema), join_cols=list(key))
    else:
        table.delete(delete_filter=In("client", list(clients)))
    return found.num_rows


def missing_columns(catalog, name, schema):
    """True when the lake table is absent or lacks a column of its definition: only a full read fills it."""
    try:
        table = catalog.load_table((NAMESPACE, name))
    except (NoSuchTableError, NoSuchNamespaceError):
        return True
    present = {field.name for field in table.schema().fields}
    return any(field.name not in present for field in schema)


def record_run(catalog, written, run_at: datetime):
    """One row per table per run, so the lake says how fresh each table is and where the next run starts."""
    identifier = (NAMESPACE, RUNS_TABLE)
    try:
        table = catalog.load_table(identifier)
    except NoSuchTableError:
        table = catalog.create_table(identifier, schema=RUNS_SCHEMA)
    with table.update_schema() as update:  # logs written before full/read_until existed gain them, empty
        update.union_by_name(RUNS_SCHEMA)
    table = catalog.load_table(identifier)
    table.append(pa.Table.from_pylist(
        [{"run_at": run_at, "table_name": w.table, "rows": w.rows, "changed": w.changed, "full_read": w.full,
          "read_until": w.read_until} for w in written], schema=RUNS_SCHEMA))


def last_runs(catalog):
    """Per table, where the last run's read ended and when the table was last read whole; a table missing
    either has no entry for it."""
    try:
        log = catalog.load_table((NAMESPACE, RUNS_TABLE)).scan().to_arrow().to_pylist()
    except (NoSuchTableError, NoSuchNamespaceError):
        return {}
    state = {}
    for run in sorted(log, key=lambda r: r["run_at"]):
        entry = state.setdefault(run["table_name"], {})
        if run.get("read_until") is not None:
            entry["read_until"] = run["read_until"]
            if run.get("full_read"):
                entry["full_at"] = run["run_at"]
    return state


def export_marker(catalog):
    """The export log's current snapshot id, which changes with every export run: a metadata read, no data.
    None before the first export."""
    try:
        snapshot = catalog.load_table((NAMESPACE, RUNS_TABLE)).current_snapshot()
    except (NoSuchTableError, NoSuchNamespaceError):
        return None
    return snapshot.snapshot_id if snapshot else None


def snapshots(catalog, name):
    return list(catalog.load_table((NAMESPACE, name)).snapshots())


def load_tables(catalog, snapshot_ids=None):
    """Every lake table as an in-memory Arrow table. `snapshot_ids` maps a table to an earlier snapshot."""
    tables = {}
    try:
        identifiers = catalog.list_tables(NAMESPACE)
    except NoSuchNamespaceError:  # nothing exported yet
        return tables
    for identifier in identifiers:
        name = identifier[-1]
        table = catalog.load_table(identifier)
        snapshot = (snapshot_ids or {}).get(name)
        tables[name] = (table.scan(snapshot_id=snapshot) if snapshot else table.scan()).to_arrow()
    return tables


# Tables whose rows belong to a case, and through it to the case's client.
CASE_TABLES = ("case_events", "case_messages", "case_requirements", "document_readings", "reply_drafts")


def for_entity(tables, entity):
    """The lake as one legal entity's Admins may see it: its clients, their accounts, transactions and outreach
    attempts, their cases
    and cases with no client (which belong to the deployment, and a deployment serves one entity), and those cases'
    events, emails, checklists, readings and drafts. Staff and the export log are the deployment's own and stay."""
    import pyarrow.compute as pc

    scoped = dict(tables)
    if "clients" not in tables:
        return scoped
    scoped["clients"] = tables["clients"].filter(pc.equal(tables["clients"]["legal_entity_id"], entity))
    clients = scoped["clients"]["client"].combine_chunks()
    for name in ("accounts", "transactions", "outreach_attempts"):
        if name in tables:
            scoped[name] = tables[name].filter(pc.is_in(tables[name]["client"], value_set=clients))
    if "cases" in tables:
        cases = tables["cases"]
        scoped["cases"] = cases.filter(pc.or_kleene(pc.is_null(cases["client"]), pc.is_in(cases["client"], value_set=clients)))
        kept = scoped["cases"]["case"].combine_chunks()
        for name in CASE_TABLES:
            if name in tables:
                scoped[name] = tables[name].filter(pc.is_in(tables[name]["case"], value_set=kept))
    return scoped


def engine_over(tables):
    """A new DuckDB connection with each table as a view of the same name. Registering Arrow is zero-copy."""
    connection = duckdb.connect()
    connection.execute("SET TimeZone = 'UTC'")
    for name, data in tables.items():
        connection.register(name, data)
    return connection


def query_engine(catalog, snapshot_ids=None):
    """DuckDB over the lake, the local SQL engine."""
    return engine_over(load_tables(catalog, snapshot_ids))

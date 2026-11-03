"""Does the lake tell the truth? The same questions, asked of the source databases and of the lake. Deleted
clients, their accounts and their transactions are left out of the lake, so the source side leaves them out too.

The source side needs a login that can read everything (VERIFY_DB_*), because the last check looks
for clients' names, emails, phone numbers and addresses in the lake, and the exporter's own login
cannot read those columns.
"""
import uuid
from dataclasses import dataclass
from datetime import date, datetime
from decimal import Decimal

from psycopg.rows import tuple_row

from . import lake
from .export import connect
from .tables import CASES, CLIENT_MANAGEMENT, OUTREACH, USER_MANAGEMENT

OPEN_DISPUTE = "category = 'TRANSACTION_DISPUTE' AND status NOT IN ('COMPLETED', 'REJECTED')"


@dataclass(frozen=True)
class Outcome:
    question: str
    source: list
    lake: list

    @property
    def matches(self):
        return self.source == self.lake


def normalise(rows):
    """Sorted tuples of plain values, so Postgres and DuckDB answers compare equal."""
    def value(v):
        if isinstance(v, Decimal):
            return f"{v:.2f}"
        if isinstance(v, float):
            return f"{Decimal(str(v)):.2f}"
        if isinstance(v, (datetime, date)):
            return v.isoformat()
        return v
    return sorted((tuple(value(v) for v in row) for row in rows), key=lambda row: tuple("" if v is None else str(v) for v in row))


def _rows(connection, sql, params=None):
    # Plain tuples: as dicts, two unnamed columns (extract(...), extract(...)) would collapse into one.
    with connection.cursor(row_factory=tuple_row) as cursor:
        return cursor.execute(sql, params).fetchall()


def _is_uuid(text):
    try:
        uuid.UUID(str(text).strip())
        return True
    except ValueError:
        return False


def checks(sources, duck):
    """(question, source rows, lake rows) for each question."""
    clients, cases, users = sources[CLIENT_MANAGEMENT], sources[CASES], sources[USER_MANAGEMENT]
    q = lambda sql: duck.execute(sql).fetchall()
    yield ("Clients by lifecycle and verification",
           _rows(clients, "SELECT lifecycle, verification_status, count(*) FROM client_management.client WHERE deleted_at IS NULL GROUP BY 1, 2"),
           q("SELECT lifecycle, verification_status, count(*) FROM clients GROUP BY 1, 2"))
    yield ("Accounts by type and status, with opening deposits",
           _rows(clients, "SELECT account_type, account_status, count(*), sum(initial_deposit) FROM client_management.bank_account WHERE client_id IN (SELECT client_id FROM client_management.client WHERE deleted_at IS NULL) "
                  "GROUP BY 1, 2"),
           q("SELECT account_type, account_status, count(*), sum(initial_deposit) FROM accounts GROUP BY 1, 2"))
    yield ("Transactions per month and status: count and total",
           _rows(clients, "SELECT extract(year FROM occurred_at)::int, extract(month FROM occurred_at)::int, status, count(*), "
                          "sum(amount) FROM client_management.bank_transaction WHERE client_id IN (SELECT client_id FROM client_management.client WHERE deleted_at IS NULL) GROUP BY 1, 2, 3"),
           q("SELECT year(occurred_at), month(occurred_at), status, count(*), sum(amount) FROM transactions GROUP BY 1, 2, 3"))
    yield ("Disputes opened per week",
           _rows(cases, "SELECT date_trunc('week', created_at)::date, count(*) FROM client_request.request_case "
                        "WHERE category = 'TRANSACTION_DISPUTE' GROUP BY 1"),
           q("SELECT CAST(date_trunc('week', created_at) AS DATE), count(*) FROM cases WHERE category = 'TRANSACTION_DISPUTE' GROUP BY 1"))
    yield ("Cases by category and status",
           _rows(cases, "SELECT category, status, count(*) FROM client_request.request_case GROUP BY 1, 2"),
           q("SELECT category, status, count(*) FROM cases GROUP BY 1, 2"))
    yield ("Median days from a case opening to its last status change, by category",
           _rows(cases, "SELECT r.category, percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM e.last - r.created_at) / 86400) "
                        "FROM client_request.request_case r JOIN (SELECT case_id, max(occurred_at) AS last FROM client_request.case_event "
                        "GROUP BY case_id) e ON e.case_id = r.id GROUP BY 1"),
           q("SELECT c.category, quantile_cont(epoch(e.last - c.created_at) / 86400, 0.5) FROM cases c JOIN "
             "(SELECT \"case\", max(occurred_at) AS last FROM case_events GROUP BY 1) e ON e.\"case\" = c.\"case\" GROUP BY 1"))

    # Across services: a case's client and a transaction's client are tokens made in different
    # databases, so these only match if tokenisation is consistent.
    disputed = [r[0] for r in _rows(cases, f"SELECT client_ref FROM client_request.request_case WHERE {OPEN_DISPUTE}") if _is_uuid(r[0])]
    yield ("Transactions of clients with an open dispute: count and total",
           _rows(clients, "SELECT count(*), sum(amount) FROM client_management.bank_transaction WHERE client_id = ANY(%s::uuid[]) AND client_id IN (SELECT client_id FROM client_management.client WHERE deleted_at IS NULL)",
                 ([str(d).strip() for d in disputed],)),
           q(f"SELECT count(*), sum(amount) FROM transactions WHERE client IN (SELECT client FROM cases WHERE {OPEN_DISPUTE})"))
    live = [str(r[0]) for r in _rows(clients, "SELECT client_id FROM client_management.client WHERE deleted_at IS NULL")]
    yield ("Outreach attempts by channel and outcome",
           _rows(sources[OUTREACH], "SELECT channel, outcome, count(*) FROM engagement_outreach.contact_attempt "
                                    "WHERE client_id = ANY(%s::uuid[]) GROUP BY 1, 2", (live,)),
           q("SELECT channel, outcome, count(*) FROM outreach_attempts GROUP BY 1, 2"))
    roles = {}
    for user_id, sub, role in _rows(users, "SELECT id, cognito_sub, role FROM user_management.crm_user"):
        roles[str(user_id)] = role
        if sub:
            roles[str(sub)] = role
    by_role = {}
    for (agent,) in _rows(cases, "SELECT assigned_user_id FROM client_request.request_case"):
        role = roles.get(str(agent))
        if role:
            by_role[role] = by_role.get(role, 0) + 1
    yield ("Cases per role of the assigned agent (case service agent ids matched to staff accounts)",
           list(by_role.items()),
           q("SELECT a.role, count(*) FROM cases c JOIN agents a ON a.agent = c.agent GROUP BY 1"))


def smallest_group(duck):
    """The fewest clients sharing one combination of gender, age band and postal sector. Clients with all
    three withheld share nothing and are left out."""
    return duck.execute(
        "SELECT min(n) FROM (SELECT count(*) AS n FROM clients WHERE coalesce(gender, age_band, postal_sector) IS NOT NULL "
        "GROUP BY gender, age_band, postal_sector)").fetchone()[0]


def personal_details(sources, duck):
    """Every name, email, phone and street address the sources hold that turns up anywhere in the lake."""
    clients, cases = sources[CLIENT_MANAGEMENT], sources[CASES]
    needles = set()
    for first, last, email, phone, address in _rows(clients, "SELECT first_name, last_name, email_normalized, phone_canonical, address FROM client_management.client"):
        needles.update({f"{first} {last}".lower(), email.lower(), phone, phone.lstrip("+"), address.lower()})
    for name, email in _rows(cases, "SELECT client_name, client_email FROM client_request.request_case"):
        needles.add(name.lower())
        if email:
            needles.add(email.lower())
    needles.update(str(r[0]) for r in _rows(clients, "SELECT client_id FROM client_management.client"))
    found = set()
    for (table,) in duck.execute("SELECT table_name FROM information_schema.tables").fetchall():
        columns = [c for c, kind in duck.execute(f"SELECT column_name, data_type FROM information_schema.columns WHERE table_name = '{table}'").fetchall()
                   if kind == "VARCHAR"]
        for column in columns:
            for (text,) in duck.execute(f'SELECT DISTINCT "{column}" FROM "{table}" WHERE "{column}" IS NOT NULL').fetchall():
                lowered = text.lower()
                found.update(n for n in needles if n and n in lowered)
    return sorted(found)


def run(env):
    sources = {db: connect(db, env, prefix="VERIFY_DB") for db in (USER_MANAGEMENT, CLIENT_MANAGEMENT, CASES, OUTREACH)}
    try:
        duck = lake.query_engine(lake.open_catalog(env))
        outcomes = [Outcome(question, normalise(src), normalise(lk)) for question, src, lk in checks(sources, duck)]
        leaks = personal_details(sources, duck)
        smallest = smallest_group(duck)
    finally:
        for connection in sources.values():
            connection.close()
    return outcomes, leaks, smallest

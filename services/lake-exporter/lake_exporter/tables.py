"""What goes into the lake: one definition per lake table.

Each table names the source columns it reads, and the exporter's database login is granted exactly
those columns (see `grants_sql`), so names, emails, phone numbers, addresses, message bodies and
notes cannot leave the source databases even by mistake. Identifiers become tokens, a date of birth
becomes an age band and a postal code a district sector.
"""
import json
from dataclasses import dataclass
from datetime import date
from typing import Callable

import pyarrow as pa

from .pseudonym import Pseudonymizer, age_band, postal_sector

USER_MANAGEMENT = "user_management"
CLIENT_MANAGEMENT = "client_management"
CASES = "client_request_case_management"
OUTREACH = "engagement_outreach"

TIMESTAMP = pa.timestamp("us", tz="UTC")
MONEY = pa.decimal128(19, 4)


@dataclass(frozen=True)
class Context:
    tokens: Pseudonymizer
    # The case service names an agent by their Cognito subject and Client Management by their CRM user
    # id; mapping subjects to ids gives each agent one token across both.
    agent_ids: dict
    today: date

    def agent(self, value):
        if value is None:
            return None
        key = str(value).strip()
        return self.tokens.token("agent", self.agent_ids.get(key, key))


@dataclass(frozen=True)
class LakeTable:
    name: str
    database: str
    reads: dict  # "schema.table" -> source columns read, the exporter login's whole column grant
    sql: str
    schema: pa.Schema
    transform: Callable[[dict, Context], dict]
    description: str
    # For the big tables: the lake columns that identify a row, and `sql` limited to rows changed since
    # %(since)s, so most runs read only those and merge them in by key. Without them the table is read
    # whole every run: small tables, and clients, whose withheld traits depend on every client.
    key: tuple = ()
    changed: str = ""


def _agents(row, ctx):
    return {"agent": ctx.tokens.token("agent", row["id"]), "role": row["role"], "status": row["status"],
            "created_at": row["created_at"], "deleted_at": row["deleted_at"]}


def _clients(row, ctx):
    return {"client": ctx.tokens.token("client", row["client_id"]), "owning_agent": ctx.agent(row["owning_agent_id"]),
            "legal_entity_id": row["legal_entity_id"], "gender": row["gender"],
            "age_band": age_band(row["date_of_birth"], ctx.today), "postal_sector": postal_sector(row["postal_code"]),
            "lifecycle": row["lifecycle"], "verification_status": row["verification_status"],
            "created_at": row["created_at"], "updated_at": row["updated_at"], "verified_at": row["verified_at"],
            "deleted_at": row["deleted_at"]}


def _accounts(row, ctx):
    return {"account": ctx.tokens.token("account", row["account_id"]), "client": ctx.tokens.token("client", row["client_id"]),
            "account_type": row["account_type"], "account_status": row["account_status"], "opening_date": row["opening_date"],
            "initial_deposit": row["initial_deposit"], "currency": row["currency"], "branch_id": row["branch_id"],
            "created_at": row["created_at"], "deleted_at": row["deleted_at"]}


def _transactions(row, ctx):
    return {"transaction": ctx.tokens.token("transaction", row["transaction_id"]),
            "account": ctx.tokens.token("account", row["account_id"]), "client": ctx.tokens.token("client", row["client_id"]),
            "source_system": row["source_system"], "type": row["type"], "amount": row["amount"], "currency": row["currency"],
            "occurred_at": row["occurred_at"], "status": row["status"], "source_updated_at": row["source_updated_at"],
            "imported_at": row["imported_at"]}


def _cases(row, ctx):
    client = ctx.tokens.client_ref(row["client_ref"])
    return {"case": ctx.tokens.token("case", row["id"]), "case_number": row["case_number"], "category": row["category"],
            "status": row["status"], "source": row["source"], "client": client, "client_linked": client is not None,
            "agent": ctx.agent(row["assigned_user_id"]), "classified_by": row["classified_by"],
            "classification_confidence": row["classification_confidence"],
            "category_needs_review": row["category_needs_review"], "received_at": row["received_at"],
            "created_at": row["created_at"], "updated_at": row["updated_at"], "due_at": row["due_at"],
            "merged_into": ctx.tokens.token("case", row["merged_into_id"]) if row["merged_into_id"] else None}


def _case_events(row, ctx):
    return {"event": ctx.tokens.token("case-event", row["id"]), "case": ctx.tokens.token("case", row["case_id"]),
            "event_type": row["event_type"], "actor": ctx.agent(row["actor_id"]), "from_status": row["from_status"],
            "to_status": row["to_status"], "occurred_at": row["occurred_at"]}


def _case_messages(row, ctx):
    return {"message": ctx.tokens.token("case-message", row["id"]), "case": ctx.tokens.token("case", row["case_id"]),
            "direction": row["direction"], "sent_by": ctx.agent(row["sent_by"]), "occurred_at": row["occurred_at"]}


def _case_requirements(row, ctx):
    return {"case": ctx.tokens.token("case", row["case_id"]), "code": row["code"], "position": row["position"],
            "status": row["status"], "has_attachment": row["attachment_id"] is not None,
            "updated_by": ctx.agent(row["updated_by"]), "updated_at": row["updated_at"]}


def _document_readings(row, ctx):
    outcomes = json.loads(row["check_outcomes"]) if row["check_outcomes"] else {}
    rules = lambda outcome: ",".join(rule for rule, got in outcomes.items() if got == outcome) or None
    return {"attachment": ctx.tokens.token("attachment", row["attachment_id"]), "case": ctx.tokens.token("case", row["case_id"]),
            "mime_type": row["mime_type"], "size_bytes": row["size_bytes"], "status": row["status"], "kind": row["kind"],
            "document_type": row["document_type"], "suggested_requirement": row["suggested_requirement"],
            "checks_passed": sum(1 for got in outcomes.values() if got == "PASS"),
            "checks_failed": sum(1 for got in outcomes.values() if got == "FAIL"),
            "checks_unknown": sum(1 for got in outcomes.values() if got == "UNKNOWN"),
            "failed_checks": rules("FAIL"), "unknown_checks": rules("UNKNOWN"), "read_at": row["read_at"]}


def _reply_drafts(row, ctx):
    return {"draft": ctx.tokens.token("reply-draft", row["id"]), "case": ctx.tokens.token("case", row["case_id"]),
            "agent": ctx.agent(row["agent_id"]), "generated_by": row["generated_by"], "model": row["model"],
            "fallback": row["fallback"], "warning_count": row["warning_count"], "drafted_at": row["drafted_at"],
            "sent": row["sent_at"] is not None, "sent_at": row["sent_at"], "changed_percent": row["changed_percent"],
            "reply_message": ctx.tokens.token("case-message", row["reply_message_id"]) if row["reply_message_id"] else None}


def _schema(*fields):
    return pa.schema([pa.field(name, kind) for name, kind in fields])


TABLES = [
    LakeTable("agents", USER_MANAGEMENT,
        {"user_management.crm_user": ("id", "cognito_sub", "role", "status", "created_at", "deleted_at")},
        "SELECT id, cognito_sub, role, status, created_at, deleted_at FROM user_management.crm_user ORDER BY id",
        _schema(("agent", pa.string()), ("role", pa.string()), ("status", pa.string()), ("created_at", TIMESTAMP),
                ("deleted_at", TIMESTAMP)),
        _agents, "CRM staff: role and status only."),
    LakeTable("clients", CLIENT_MANAGEMENT,
        {"client_management.client": ("client_id", "legal_entity_id", "owning_agent_id", "gender", "date_of_birth",
                                      "postal_code", "lifecycle", "verification_status", "created_at", "updated_at",
                                      "verified_at", "deleted_at")},
        "SELECT client_id, legal_entity_id, owning_agent_id, gender, date_of_birth, postal_code, lifecycle, "
        "verification_status, created_at, updated_at, verified_at, deleted_at FROM client_management.client ORDER BY client_id",
        _schema(("client", pa.string()), ("owning_agent", pa.string()), ("legal_entity_id", pa.string()), ("gender", pa.string()),
                ("age_band", pa.string()), ("postal_sector", pa.string()), ("lifecycle", pa.string()),
                ("verification_status", pa.string()), ("created_at", TIMESTAMP), ("updated_at", TIMESTAMP),
                ("verified_at", TIMESTAMP), ("deleted_at", TIMESTAMP)),
        _clients, "Clients without names or contact details: age band and postal sector instead. Gender, age band or "
                  "postal sector is blank where fewer than 5 clients share the combination. Deleted clients are left out, "
                  "with their accounts and transactions; their cases stay, with no client."),
    LakeTable("accounts", CLIENT_MANAGEMENT,
        {"client_management.bank_account": ("account_id", "client_id", "account_type", "account_status", "opening_date",
                                            "initial_deposit", "currency", "branch_id", "created_at", "deleted_at")},
        "SELECT account_id, client_id, account_type, account_status, opening_date, initial_deposit, currency, branch_id, "
        "created_at, deleted_at FROM client_management.bank_account ORDER BY account_id",
        _schema(("account", pa.string()), ("client", pa.string()), ("account_type", pa.string()), ("account_status", pa.string()),
                ("opening_date", pa.date32()), ("initial_deposit", MONEY), ("currency", pa.string()), ("branch_id", pa.string()),
                ("created_at", TIMESTAMP), ("deleted_at", TIMESTAMP)),
        _accounts, "Bank accounts."),
    LakeTable("transactions", CLIENT_MANAGEMENT,
        {"client_management.bank_transaction": ("transaction_id", "client_id", "account_id", "source_system", "type", "amount",
                                                "currency", "occurred_at", "status", "source_updated_at", "imported_at")},
        "SELECT transaction_id, client_id, account_id, source_system, type, amount, currency, occurred_at, status, "
        "source_updated_at, imported_at FROM client_management.bank_transaction ORDER BY transaction_id",
        _schema(("transaction", pa.string()), ("account", pa.string()), ("client", pa.string()), ("source_system", pa.string()),
                ("type", pa.string()), ("amount", MONEY), ("currency", pa.string()), ("occurred_at", TIMESTAMP),
                ("status", pa.string()), ("source_updated_at", TIMESTAMP), ("imported_at", TIMESTAMP)),
        _transactions, "Imported bank transactions, without the bank's own reference.",
        # Client Management sets imported_at when it imports a transaction and again when it applies an update.
        key=("transaction",),
        changed="SELECT transaction_id, client_id, account_id, source_system, type, amount, currency, occurred_at, status, "
                "source_updated_at, imported_at FROM client_management.bank_transaction WHERE imported_at > %(since)s "
                "ORDER BY transaction_id"),
    LakeTable("cases", CASES,
        {"client_request.request_case": ("id", "case_number", "category", "status", "source", "client_ref", "assigned_user_id",
                                         "classified_by", "classification_confidence",
                                         "category_needs_review", "received_at", "created_at", "updated_at", "due_at",
                                         "merged_into_id")},
        "SELECT id, case_number, category, status, source, client_ref, assigned_user_id, classified_by, "
        "classification_confidence, category_needs_review, received_at, created_at, updated_at, due_at, merged_into_id "
        "FROM client_request.request_case ORDER BY id",
        _schema(("case", pa.string()), ("case_number", pa.string()), ("category", pa.string()), ("status", pa.string()),
                ("source", pa.string()), ("client", pa.string()), ("client_linked", pa.bool_()), ("agent", pa.string()),
                ("classified_by", pa.string()), ("classification_confidence", pa.decimal128(3, 2)),
                ("category_needs_review", pa.bool_()), ("received_at", TIMESTAMP), ("created_at", TIMESTAMP),
                ("updated_at", TIMESTAMP), ("due_at", TIMESTAMP), ("merged_into", pa.string())),
        _cases, "Client requests, without the client's name, email, subject or text. due_at is the deadline; merged_into "
                "is the earlier case a repeat was merged into.",
        # Every change to a case, its checklist or its emails moves updated_at.
        key=("case",),
        changed="SELECT id, case_number, category, status, source, client_ref, assigned_user_id, "
                "classified_by, classification_confidence, category_needs_review, received_at, created_at, updated_at, "
                "due_at, merged_into_id FROM client_request.request_case WHERE updated_at > %(since)s ORDER BY id"),
    LakeTable("case_events", CASES,
        {"client_request.case_event": ("id", "case_id", "event_type", "actor_id", "from_status", "to_status", "occurred_at")},
        "SELECT id, case_id, event_type, actor_id, from_status, to_status, occurred_at FROM client_request.case_event ORDER BY id",
        _schema(("event", pa.string()), ("case", pa.string()), ("event_type", pa.string()), ("actor", pa.string()),
                ("from_status", pa.string()), ("to_status", pa.string()), ("occurred_at", TIMESTAMP)),
        _case_events, "Each case's timeline, without notes.",
        # Events are only added, stamped when they are written.
        key=("event",),
        changed="SELECT id, case_id, event_type, actor_id, from_status, to_status, occurred_at FROM client_request.case_event "
                "WHERE occurred_at > %(since)s ORDER BY id"),
    LakeTable("case_messages", CASES,
        {"client_request.case_message": ("id", "case_id", "direction", "sent_by", "occurred_at")},
        "SELECT id, case_id, direction, sent_by, occurred_at FROM client_request.case_message ORDER BY id",
        _schema(("message", pa.string()), ("case", pa.string()), ("direction", pa.string()), ("sent_by", pa.string()),
                ("occurred_at", TIMESTAMP)),
        _case_messages, "When emails went in and out, never their addresses, subjects or text.",
        # occurred_at is when the email was sent, which can be long before it was fetched; adding one moves
        # its case's updated_at, so the emails of cases changed since are read.
        key=("message",),
        changed="SELECT id, case_id, direction, sent_by, occurred_at FROM client_request.case_message WHERE case_id IN "
                "(SELECT id FROM client_request.request_case WHERE updated_at > %(since)s) ORDER BY id"),
    LakeTable("case_requirements", CASES,
        {"client_request.case_requirement": ("case_id", "code", "position", "status", "attachment_id", "updated_by", "updated_at")},
        "SELECT case_id, code, position, status, attachment_id, updated_by, updated_at FROM client_request.case_requirement "
        "ORDER BY case_id, position",
        _schema(("case", pa.string()), ("code", pa.string()), ("position", pa.int32()), ("status", pa.string()),
                ("has_attachment", pa.bool_()), ("updated_by", pa.string()), ("updated_at", TIMESTAMP)),
        _case_requirements, "Checklist items and their state, without notes.",
        key=("case", "code"),
        changed="SELECT case_id, code, position, status, attachment_id, updated_by, updated_at FROM client_request.case_requirement "
                "WHERE case_id IN (SELECT id FROM client_request.request_case WHERE updated_at > %(since)s) ORDER BY case_id, position"),
    LakeTable("document_readings", CASES,
        {"client_request.attachment_reading": ("attachment_id", "status", "kind", "document_type", "suggested_requirement", "check_outcomes",
                                               "read_at"),
         "client_request.case_attachment": ("id", "case_id", "mime_type", "size_bytes")},
        "SELECT r.attachment_id, a.case_id, a.mime_type, a.size_bytes, r.status, r.kind, r.document_type, r.suggested_requirement, "
        "r.check_outcomes, r.read_at FROM client_request.attachment_reading r JOIN client_request.case_attachment a ON a.id = r.attachment_id "
        "ORDER BY r.attachment_id",
        _schema(("attachment", pa.string()), ("case", pa.string()), ("mime_type", pa.string()), ("size_bytes", pa.int64()),
                ("status", pa.string()), ("kind", pa.string()), ("document_type", pa.string()), ("suggested_requirement", pa.string()),
                ("checks_passed", pa.int32()), ("checks_failed", pa.int32()), ("checks_unknown", pa.int32()), ("failed_checks", pa.string()),
                ("unknown_checks", pa.string()), ("read_at", TIMESTAMP)),
        _document_readings, "What kind of document each attachment was and how its checks against the checklist came out, never "
                            "its file name or anything read from it.",
        # A reading is stamped each time the attachment is read or read again.
        key=("attachment",),
        changed="SELECT r.attachment_id, a.case_id, a.mime_type, a.size_bytes, r.status, r.kind, r.document_type, r.suggested_requirement, "
                "r.check_outcomes, r.read_at FROM client_request.attachment_reading r JOIN client_request.case_attachment a ON a.id = r.attachment_id "
                "WHERE r.read_at > %(since)s ORDER BY r.attachment_id"),
]

# Draft reply's use. The draft's text stays in the case service: this login is never granted it.
TABLES.append(LakeTable("reply_drafts", CASES,
    {"client_request.reply_draft_use": ("id", "case_id", "agent_id", "generated_by", "model", "fallback", "warning_count",
                                        "drafted_at", "reply_message_id", "sent_at", "changed_percent")},
    "SELECT id, case_id, agent_id, generated_by, model, fallback, warning_count, drafted_at, reply_message_id, sent_at, "
    "changed_percent FROM client_request.reply_draft_use ORDER BY id",
    _schema(("draft", pa.string()), ("case", pa.string()), ("agent", pa.string()), ("generated_by", pa.string()),
            ("model", pa.string()), ("fallback", pa.string()), ("warning_count", pa.int32()), ("drafted_at", TIMESTAMP),
            ("sent", pa.bool_()), ("sent_at", TIMESTAMP), ("changed_percent", pa.int32()), ("reply_message", pa.string())),
    _reply_drafts, "Each use of Draft reply: who wrote it (model or template, and why the template), whether a reply was "
                   "sent after it and how much of it the agent changed, never its text.",
    # A draft is written once, then updated once when a reply is sent.
    key=("draft",),
    changed="SELECT id, case_id, agent_id, generated_by, model, fallback, warning_count, drafted_at, reply_message_id, sent_at, "
            "changed_percent FROM client_request.reply_draft_use WHERE drafted_at > %(since)s OR sent_at > %(since)s ORDER BY id"))

def _outreach_attempts(row, ctx):
    return {"attempt": ctx.tokens.token("outreach-attempt", row["attempt_id"]), "client": ctx.tokens.token("client", row["client_id"]),
            "agent": ctx.agent(row["agent_id"]), "legal_entity_id": row["legal_entity_id"], "direction": row["direction"],
            "channel": row["channel"], "purpose": row["purpose"], "outcome": row["outcome"], "occurred_at": row["occurred_at"]}


# Contact attempts Agents logged in Engagement & Outreach: how and when a client was contacted and how it went, never
# the notes, call length or callback time.
TABLES.append(LakeTable("outreach_attempts", OUTREACH,
    {"engagement_outreach.contact_attempt": ("attempt_id", "client_id", "agent_id", "legal_entity_id", "direction", "channel",
                                             "purpose", "outcome", "occurred_at", "recorded_at")},
    # recorded_at is read only to find the attempts logged since the last run; the lake does not keep it.
    "SELECT attempt_id, client_id, agent_id, legal_entity_id, direction, channel, purpose, outcome, occurred_at, recorded_at "
    "FROM engagement_outreach.contact_attempt ORDER BY attempt_id",
    _schema(("attempt", pa.string()), ("client", pa.string()), ("agent", pa.string()), ("legal_entity_id", pa.string()),
            ("direction", pa.string()), ("channel", pa.string()), ("purpose", pa.string()), ("outcome", pa.string()),
            ("occurred_at", TIMESTAMP)),
    _outreach_attempts, "Each contact attempt an Agent logged with a client: direction (OUTBOUND or INBOUND), channel, "
                        "purpose and outcome, and when it happened, never the notes or call length.",
    # An attempt is written once, when it is logged (recorded_at), and never changed.
    key=("attempt",),
    changed="SELECT attempt_id, client_id, agent_id, legal_entity_id, direction, channel, purpose, outcome, occurred_at, recorded_at "
            "FROM engagement_outreach.contact_attempt WHERE recorded_at > %(since)s ORDER BY attempt_id"))

READER_ROLE = "crm_lake_reader"


def grants_sql(role=READER_ROLE):
    """Statements an administrator runs once per database: the reader sees only the columns above."""
    by_database = {}
    for table in TABLES:
        for source, columns in table.reads.items():
            by_database.setdefault(table.database, {}).setdefault(source, set()).update(columns)
    statements = {}
    for database, sources in by_database.items():
        lines = [f"GRANT CONNECT ON DATABASE {database} TO {role};"]
        for schema in sorted({source.split(".")[0] for source in sources}):
            lines.append(f"GRANT USAGE ON SCHEMA {schema} TO {role};")
        for source, columns in sorted(sources.items()):
            lines.append(f"GRANT SELECT ({', '.join(sorted(columns))}) ON {source} TO {role};")
        statements[database] = lines
    return statements

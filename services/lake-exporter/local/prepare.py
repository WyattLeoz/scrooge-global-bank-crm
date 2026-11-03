"""Source databases for a local lake run, built the way dev builds them. Local only: run.sh calls it.

  provision  create the four service databases and their logins (scripts/db/provision.py)
  seed       demo staff, clients, accounts, transactions and cases (scripts/db/seed_demo.py), a few
             weeks of case history, and the exporter's read-only login with its column grants
  change     what happens between two exports: a new transaction and a case closed
"""
import json
import os
import random
import sys
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, "/repo/scripts/db")
sys.path.insert(0, "/repo/services/lake-exporter")

import provision  # noqa: E402
import seed_demo  # noqa: E402
from lake_exporter import setup  # noqa: E402
from lake_exporter.tables import READER_ROLE  # noqa: E402

STATE = Path("/state")
SERVICES = {"user_management": "user_management", "client_management": "client_management",
            "client_request_case_management": "client_request", "engagement_outreach": "engagement_outreach"}
NOW = datetime.now(timezone.utc).replace(microsecond=0)
# Four Agents and one Admin. Agent 4 has not signed in yet, so has no Cognito subject and no cases.
STAFF = [(uuid.uuid5(seed_demo.NAMESPACE, f"local-staff-{n}"), f"local-sub-{n}" if n != 4 else None, "AGENT" if n else "ADMIN")
         for n in range(5)]


class Secrets:
    def __init__(self):
        self.values = {}

    def describe_secret(self, *, SecretId):
        return {}

    def put_secret_value(self, *, SecretId, SecretString):
        self.values[SecretId] = json.loads(SecretString)


def provision_all():
    store = Secrets()
    for database, schema in SERVICES.items():
        config = dict(database=database, schema=schema, app_secret=f"{database}-app", migrator_secret=f"{database}-migrator")
        provision.provision_database(config, store)
        if database == "client_management":
            provision.provision_importer(config, store)
    STATE.mkdir(exist_ok=True)
    (STATE / "migrators.json").write_text(json.dumps({d: store.values[f"{d}-migrator"] for d in SERVICES}))


def seed():
    with provision.connect("user_management") as connection:
        for crm_id, sub, role in STAFF:
            connection.execute(
                "INSERT INTO user_management.crm_user (id, cognito_sub, first_name, last_name, email, email_normalized, role, status) "
                "VALUES (%s, %s, 'Local', %s, %s, %s, %s, 'ACTIVE') ON CONFLICT DO NOTHING",
                (crm_id, sub, f"Staff{str(crm_id)[:4]}", f"staff-{crm_id}@example.com", f"staff-{crm_id}@example.com", role))
    agents = [(str(crm_id), sub) for crm_id, sub, role in STAFF if role == "AGENT"]
    with seed_demo.connect("client_management") as connection:
        # Throwaway NRIC keys: the lake never reads NRICs, and the seed now stores them as Client Management does.
        keys = seed_demo.NricKeys(os.urandom(32), os.urandom(32), "local-v1")
        added, _, _ = seed_demo.seed(connection, [a for a, _ in agents], 'sg', NOW, keys)
        print(f"Demo clients: {added}")
    with seed_demo.connect("client_request_case_management") as connection:
        print(f"Demo cases: {seed_demo.seed_cases(connection, agents, NOW)}")
        history(connection)
    outreach()
    reader_login()


def outreach():
    """A few weeks of contact attempts with the demo clients, as Agents log them on the Follow-ups board."""
    rng = random.Random(11)
    with seed_demo.connect("client_management") as connection:
        clients = connection.execute("SELECT client_id, owning_agent_id FROM client_management.client WHERE deleted_at IS NULL "
                                     "ORDER BY client_id").fetchall()
    with seed_demo.connect("engagement_outreach") as connection:
        for n, (client_id, agent) in enumerate(clients):
            for _ in range(rng.randint(0, 3)):
                at = NOW - timedelta(days=rng.randint(0, 40), hours=rng.randint(0, 9))
                channel = rng.choice(["PHONE", "SMS", "EMAIL", "BRANCH"])
                outcome = rng.choice(["CONNECTED", "INTERESTED", "NOT_INTERESTED"] + ([] if channel == "BRANCH" else ["NO_ANSWER"]))
                connection.execute(
                    "INSERT INTO engagement_outreach.contact_attempt (attempt_id, client_id, agent_id, legal_entity_id, direction, channel, "
                    "purpose, outcome, notes, occurred_at, recorded_at, recorded_by, idempotency_key, source) VALUES (%s, %s, %s, 'sg', "
                    "'OUTBOUND', %s, 'RELATIONSHIP', %s, 'Talked about their savings.', %s, %s, %s, %s, 'AGENT')",
                    (uuid.uuid4(), client_id, agent, channel, outcome, at, at, agent, f"local-{uuid.uuid4()}"))
    print(f"Contact attempts for {len(clients)} clients")


def history(connection):
    """Spread the demo cases over six weeks and move some along, as weeks of real work would."""
    rng = random.Random(7)
    subject = {str(crm_id): sub for crm_id, sub, _ in STAFF}  # Case events still name the agent by Cognito subject.
    cases = connection.execute("SELECT id, category, assigned_user_id FROM client_request.request_case ORDER BY case_number").fetchall()
    for case_id, category, user_id in cases:
        agent = subject.get(str(user_id))
        opened = NOW - timedelta(days=rng.randint(1, 42), hours=rng.randint(0, 9))
        connection.execute("UPDATE client_request.request_case SET created_at = %s, updated_at = %s, received_at = %s, source = 'GMAIL' "
                           "WHERE id = %s", (opened, opened, opened, case_id))
        connection.execute("UPDATE client_request.case_event SET occurred_at = %s WHERE case_id = %s", (opened, case_id))
        connection.execute(
            "INSERT INTO client_request.case_message (id, case_id, direction, gmail_message_id, from_address, subject, body_text, occurred_at) "
            "VALUES (%s, %s, 'INBOUND', %s, 'client@example.com', 'Request', 'See the case.', %s) ON CONFLICT DO NOTHING",
            (uuid.uuid5(seed_demo.NAMESPACE, f"message-{case_id}"), case_id, f"local-{case_id}", opened))
        path = rng.choice([[], ["IN_REVIEW"], ["IN_REVIEW", "NEEDS_INFORMATION"], ["IN_REVIEW", "APPROVED", "COMPLETED"],
                           ["IN_REVIEW", "REJECTED"]])
        status, at = "NEW", opened
        for step in path:
            at += timedelta(hours=rng.randint(2, 96))
            if at > NOW:
                break
            connection.execute(
                "INSERT INTO client_request.case_event (id, case_id, event_type, actor_id, from_status, to_status, note, occurred_at) "
                "VALUES (%s, %s, 'STATUS_CHANGED', %s, %s, %s, 'Checked by the agent.', %s)",
                (uuid.uuid4(), case_id, agent, status, step, at))
            status = step
        connection.execute("UPDATE client_request.request_case SET status = %s, updated_at = %s WHERE id = %s", (status, at, case_id))
    # A hand-entered case for someone who is not a client yet.
    walk_in = uuid.uuid5(seed_demo.NAMESPACE, "local-walk-in")
    connection.execute(
        "INSERT INTO client_request.request_case (id, case_number, category, client_name, client_ref, details, status, assigned_user_id, "
        "version, created_at, updated_at, source, category_needs_review) VALUES (%s, 'CASE-2026-9001', 'GENERAL_ENQUIRY', 'Tan Ah Kow', "
        "'Walk-in Tan Ah Kow', 'Asked about opening an account.', 'NEW', %s, 0, %s, %s, 'MANUAL', false) ON CONFLICT DO NOTHING",
        (walk_in, STAFF[1][0], NOW - timedelta(days=3), NOW - timedelta(days=3)))


def reader_login():
    """The same code the AWS setup task runs, with the password kept in a local file instead of a secret."""
    password = uuid.uuid4().hex + uuid.uuid4().hex
    setup.ensure_reader(provision.connect, password)
    (STATE / "reader.json").write_text(json.dumps({"username": READER_ROLE, "password": password}))


def change():
    with seed_demo.connect("client_management") as connection:
        # The tables' triggers name other tables without a schema, as the service's own sessions do.
        connection.execute("SET search_path TO client_management")
        client, account = connection.execute("SELECT client_id, account_id FROM client_management.bank_account ORDER BY account_id LIMIT 1").fetchone()
        connection.execute(
            "INSERT INTO client_management.bank_transaction (transaction_id, source_system, bank_transaction_id, client_id, account_id, "
            "legal_entity_id, type, amount, currency, occurred_at, status, imported_at) VALUES (%s, 'DEMO', %s, %s, %s, 'sg', 'WITHDRAWAL', "
            "64.30, 'SGD', %s, 'COMPLETED', %s)", (uuid.uuid4(), f"LOCAL-{uuid.uuid4()}", client, account, NOW, NOW))
    with seed_demo.connect("client_request_case_management") as connection:
        case_id, user_id, status = connection.execute(
            "SELECT id, assigned_user_id, status FROM client_request.request_case WHERE status = 'NEW' ORDER BY case_number LIMIT 1").fetchone()
        agent = {str(crm_id): sub for crm_id, sub, _ in STAFF}.get(str(user_id))
        connection.execute("UPDATE client_request.request_case SET status = 'REJECTED', updated_at = %s WHERE id = %s", (NOW, case_id))
        connection.execute(
            "INSERT INTO client_request.case_event (id, case_id, event_type, actor_id, from_status, to_status, note, occurred_at) "
            "VALUES (%s, %s, 'STATUS_CHANGED', %s, %s, 'REJECTED', 'Duplicate of another case.', %s)", (uuid.uuid4(), case_id, agent, status, NOW))
        connection.execute(
            "INSERT INTO client_request.reply_draft_use (id, case_id, agent_id, generated_by, model, fallback, warning_count, draft_text, "
            "drafted_at) VALUES (%s, %s, %s, 'model', 'apac.amazon.nova-lite-v1:0', NULL, 1, 'Dear client, we are looking into it.', %s)",
            (uuid.uuid4(), case_id, agent, NOW))
    with seed_demo.connect("engagement_outreach") as connection:
        connection.execute(
            "INSERT INTO engagement_outreach.contact_attempt (attempt_id, client_id, agent_id, legal_entity_id, direction, channel, purpose, "
            "outcome, occurred_at, recorded_at, recorded_by, idempotency_key, source) VALUES (%s, %s, 'local-agent', 'sg', 'OUTBOUND', 'PHONE', "
            "'SERVICE', 'CONNECTED', %s, %s, 'local-agent', %s, 'AGENT')", (uuid.uuid4(), client, NOW, NOW, f"local-{uuid.uuid4()}"))
    print("Added one transaction, rejected one case, recorded one Draft reply use and logged one contact attempt")


if __name__ == "__main__":
    os.environ.setdefault("DB_SSLMODE", "disable")
    {"provision": provision_all, "seed": seed, "change": change}[sys.argv[1]]()

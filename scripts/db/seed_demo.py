"""Dev-only demo data: fake Singapore clients, accounts, transactions and cases for every Agent.

Runs as an ECS task after staff seeding on dev Start, Resume and Deploy. Each Agent gets the
same five clients' worth of data, with problems planted for dispute cases. An Agent that
already has its demo data is skipped, so repeat runs change nothing. Transactions use
source_system DEMO, and client emails use the reserved example.com domain, so demo rows are
easy to tell from real ones. ECS injects the admin credentials, as for provision.py.
"""
import json
import os
import random
import sys
import uuid
from datetime import date, datetime, time, timedelta, timezone
from decimal import Decimal

import psycopg

NAMESPACE = uuid.UUID("5d3f0f8e-2c41-4f2a-9a57-6b1d1d3c0e11")
SOURCE_SYSTEM = "DEMO"
SGT = timezone(timedelta(hours=8))
HISTORY_DAYS = 90

NAMES = [
    ("Wei Ming", "Tan", "MALE"), ("Mei Ling", "Lim", "FEMALE"), ("Arjun", "Pillai", "MALE"),
    ("Hui Min", "Ng", "FEMALE"), ("Jun Jie", "Wong", "MALE"), ("Priya", "Nair", "FEMALE"),
    ("Muhammad Faiz", "Ismail", "MALE"), ("Xin Yi", "Chua", "FEMALE"), ("Kumar", "Subramaniam", "MALE"),
    ("Shu Fen", "Goh", "FEMALE"), ("Daniel", "Lee", "MALE"), ("Nur Aisyah", "Hamid", "FEMALE"),
    ("Kai Wen", "Teo", "MALE"), ("Rachel", "Koh", "FEMALE"), ("Ravi", "Menon", "MALE"),
]
ADDRESSES = [
    ("Blk 216 Ang Mo Kio Avenue 1 #08-112", "560216"), ("10 Tampines Central 1 #14-03", "529536"),
    ("Blk 305 Bukit Batok Street 31 #05-221", "650305"), ("18 Marina Gardens Drive #22-07", "018953"),
    ("Blk 642 Jurong West Street 61 #11-58", "640642"), ("25 Holland Grove Road", "278802"),
    ("Blk 118 Bedok North Road #03-45", "460118"), ("8 Sengkang East Way #09-16", "548595"),
]
BRANCHES = ["SG-CBD-01", "SG-AMK-02", "SG-TPN-03", "SG-JUR-04"]

# One planted problem per client slot, for dispute and enquiry cases.
SCENARIOS = ["duplicate-charge", "unrecognised-withdrawal", "failed-then-charged", "stuck-pending", "new-client"]


def demo_id(*parts):
    return uuid.uuid5(NAMESPACE, ":".join(str(part) for part in parts))


def money(value):
    return Decimal(value).quantize(Decimal("0.01"))


def agent_dataset(agent_id, agent_index, now):
    """Rows for one Agent's demo clients. Pure: the same Agent and time give the same rows."""
    agent = str(agent_id).lower()
    # A hash of the whole id, so Agents whose ids share a prefix still get distinct emails.
    suffix = demo_id("suffix", agent).hex[:8]
    clients, accounts, transactions = [], [], []
    for slot, scenario in enumerate(SCENARIOS):
        rng = random.Random(f"{agent}:{slot}")
        first, last, gender = NAMES[(agent_index * len(SCENARIOS) + slot) % len(NAMES)]
        street, postal = ADDRESSES[rng.randrange(len(ADDRESSES))]
        client_id = demo_id("client", agent, slot)
        active = scenario != "new-client"
        created = now - timedelta(days=rng.randint(400, 2200)) if active else now - timedelta(days=2)
        clients.append(dict(
            record_id=demo_id("record", agent, slot), client_id=client_id, owning_agent_id=agent,
            first_name=first, last_name=last, gender=gender,
            date_of_birth=date(rng.randint(1962, 2002), rng.randint(1, 12), rng.randint(1, 28)),
            email_normalized=f"{first.replace(' ', '').lower()}.{last.lower()}.{suffix}@example.com",
            phone_canonical=f"+65{8 + client_id.int % 2}{client_id.int % 10_000_000:07d}",
            address=street, postal_code=postal,
            lifecycle="ACTIVE" if active else "INACTIVE",
            verification_status="APPROVED" if active else "UNVERIFIED",
            verified_by=agent if active else None, verified_at=now if active else None,
            verified_profile_version=0 if active else None, created_at=created, updated_at=now,
        ))
        savings = dict(account_id=demo_id("account", agent, slot, "savings"), client_id=client_id,
                       account_type="Savings", account_status="Active" if active else "Pending",
                       opening_date=created.astimezone(SGT).date(),
                       initial_deposit=money(rng.randint(1000, 20000)) if active else money(0),
                       branch_id=BRANCHES[rng.randrange(len(BRANCHES))], created_at=created)
        accounts.append(savings)
        if not active:
            continue
        checking = dict(savings, account_id=demo_id("account", agent, slot, "checking"),
                        account_type="Checking", initial_deposit=money(500))
        accounts.append(checking)
        rows = everyday_activity(rng, savings, checking, now) + planted(scenario, rng, checking, now)
        for number, row in enumerate(sorted(rows, key=lambda row: row["occurred_at"])):
            transactions.append(dict(
                row, transaction_id=demo_id("transaction", agent, slot, number), client_id=client_id,
                bank_transaction_id=f"DEMO-{suffix}-{slot}-{number:04d}",
                source_updated_at=None if row["status"] == "PENDING" else row["occurred_at"],
                imported_at=now))
    return clients, accounts, transactions


def at(day, hour, minute):
    return datetime.combine(day, time(hour, minute), SGT).astimezone(timezone.utc)


def row(account, kind, amount, occurred_at, status="COMPLETED"):
    return dict(account_id=account["account_id"], type=kind, amount=money(amount),
                occurred_at=occurred_at, status=status)


def everyday_activity(rng, savings, checking, now):
    """Monthly salary and transfers into Savings, card-style spending from Checking."""
    rows = []
    today = now.astimezone(SGT).date()
    salary = rng.randint(4200, 7800)
    for day_offset in range(HISTORY_DAYS, 0, -1):
        day = today - timedelta(days=day_offset)
        if day.day == 25:
            rows.append(row(savings, "DEPOSIT", salary, at(day, 9, 0)))
            rows.append(row(savings, "WITHDRAWAL", 1500, at(day, 9, 5)))
            rows.append(row(checking, "DEPOSIT", 1500, at(day, 9, 5)))
        if day.day == 3:
            rows.append(row(checking, "WITHDRAWAL", f"{rng.randint(85, 140)}.{rng.randint(0, 99):02d}", at(day, 7, 30)))
        for _ in range(rng.choice([0, 0, 1, 1, 2])):
            rows.append(row(checking, "WITHDRAWAL", f"{rng.randint(3, 180)}.{rng.randint(0, 99):02d}",
                            at(day, rng.randint(8, 22), rng.randint(0, 59))))
    # The last day's spending has not settled yet.
    yesterday = today - timedelta(days=1)
    rows.append(row(checking, "WITHDRAWAL", f"{rng.randint(5, 60)}.{rng.randint(0, 99):02d}", at(yesterday, 20, 15), "PENDING"))
    return rows


def planted(scenario, rng, checking, now):
    today = now.astimezone(SGT).date()
    if scenario == "duplicate-charge":
        day = today - timedelta(days=10)
        return [row(checking, "WITHDRAWAL", "89.90", at(day, 19, 42)), row(checking, "WITHDRAWAL", "89.90", at(day, 19, 43))]
    if scenario == "unrecognised-withdrawal":
        return [row(checking, "WITHDRAWAL", "2450.00", at(today - timedelta(days=6), 2, 13))]
    if scenario == "failed-then-charged":
        day = today - timedelta(days=4)
        return [row(checking, "WITHDRAWAL", "156.40", at(day, 12, 5), "FAILED"),
                row(checking, "WITHDRAWAL", "156.40", at(day, 12, 6))]
    if scenario == "stuck-pending":
        return [row(checking, "WITHDRAWAL", "320.00", at(today - timedelta(days=8), 15, 30), "PENDING")]
    return []


CLIENT_COLUMNS = ["record_id", "client_id", "legal_entity_id", "owning_agent_id", "first_name", "last_name",
                  "date_of_birth", "gender", "email_normalized", "phone_canonical", "address", "city", "state",
                  "country", "postal_code", "lifecycle", "verification_status", "verified_by", "verified_at",
                  "verified_profile_version", "created_at", "updated_at"]
ACCOUNT_COLUMNS = ["account_id", "client_id", "legal_entity_id", "account_type", "account_status", "opening_date",
                   "initial_deposit", "currency", "branch_id", "created_at"]
TRANSACTION_COLUMNS = ["transaction_id", "source_system", "bank_transaction_id", "client_id", "account_id",
                       "legal_entity_id", "type", "amount", "currency", "occurred_at", "status",
                       "source_updated_at", "imported_at"]


def insert(table, columns):
    return (f"INSERT INTO client_management.{table} ({', '.join(columns)}) "
            f"VALUES ({', '.join('%(' + column + ')s' for column in columns)}) ON CONFLICT DO NOTHING")


def seed(connection, agent_ids, legal_entity, now):
    """Insert demo rows for Agents that have none yet; returns how many Agents were seeded."""
    seeded = 0
    # The tables' triggers name other tables without a schema, as the service's own sessions do.
    connection.execute("SET search_path TO client_management")
    for index, agent_id in enumerate(agent_ids):
        clients, accounts, transactions = agent_dataset(agent_id, index, now)
        if connection.execute("SELECT 1 FROM client_management.client WHERE legal_entity_id = %s AND client_id = %s",
                              (legal_entity, clients[0]["client_id"])).fetchone():
            continue
        with connection.transaction():
            created = set()
            for client in clients:
                values = dict(client, legal_entity_id=legal_entity, city="Singapore", state="Singapore", country="Singapore")
                # A clash with an existing email or phone skips that client rather than failing the run.
                if connection.execute(insert("client", CLIENT_COLUMNS) + " RETURNING client_id", values).fetchone():
                    created.add(client["client_id"])
            for account in accounts:
                if account["client_id"] in created:
                    connection.execute(insert("bank_account", ACCOUNT_COLUMNS), dict(account, legal_entity_id=legal_entity, currency="SGD"))
            for transaction in transactions:
                if transaction["client_id"] in created:
                    connection.execute(insert("bank_transaction", TRANSACTION_COLUMNS),
                                       dict(transaction, legal_entity_id=legal_entity, source_system=SOURCE_SYSTEM, currency="SGD"))
        seeded += 1
        print(f"Seeded demo clients for Agent {agent_id}", flush=True)
    return seeded


# The checklist the case service gives each category, in order (RequirementCode.forCategory); a test
# checks this against the Java enum so the two cannot drift apart.
REQUIREMENTS = {
    "PERSONAL_DETAILS_CHANGE": ["NEW_DETAILS_STATED", "IDENTITY_DOCUMENT", "PROOF_OF_NEW_DETAILS"],
    "TRANSACTION_DISPUTE": ["TRANSACTION_DETAILS", "STATEMENT", "DISPUTE_REASON", "CARD_STATUS"],
    "GENERAL_ENQUIRY": [],
}

# One open case per planted problem, written as the client would, plus an address change and a question.
CASES = [
    ("duplicate-charge", 0, "TRANSACTION_DISPUTE", "Charged twice for one order",
     "Hi, I was charged S$89.90 twice for the same online order about 10 days ago. Please check and reverse one of them."),
    ("unrecognised-withdrawal", 1, "TRANSACTION_DISPUTE", "Withdrawal I did not make",
     "There is a withdrawal of S$2,450.00 at about 2am last week that I did not make. My card is still with me."),
    ("failed-then-charged", 2, "TRANSACTION_DISPUTE", "Failed payment but money deducted",
     "My S$156.40 payment showed as failed a few days ago but the money still left my account. Why was I charged?"),
    ("stuck-pending", 3, "TRANSACTION_DISPUTE", "Payment pending for over a week",
     "A S$320.00 payment has been pending for over a week. When will it go through?"),
    ("address-change", 0, "PERSONAL_DETAILS_CHANGE", "New address",
     "I have moved to 25 Holland Grove Road, Singapore 278802. Please update my address."),
    ("question", 4, "GENERAL_ENQUIRY", "Opening a joint account",
     "Hello, what documents do I need to open a joint account with my spouse?"),
]


def seed_cases(connection, agents_with_subjects, now):
    """Open demo cases for Agents who have signed in; returns how many cases were created.

    The case service names an agent by their Cognito subject, which User Management records at first
    sign-in, so an Agent who has not signed in yet gets cases on a later run. Each case is skipped if it
    already exists, so a new kind added later still reaches Agents seeded before.
    """
    connection.execute("SET search_path TO client_request")
    created = 0
    for index, (agent_id, subject) in enumerate(agents_with_subjects):
        if not subject:
            continue
        clients = agent_dataset(agent_id, index, now)[0]
        for key, slot, category, title, details in CASES:
            case_id = demo_id("case", agent_id, key)
            if connection.execute("SELECT 1 FROM request_case WHERE id = %s", (case_id,)).fetchone():
                continue
            client = clients[slot]
            name = f"{client['first_name']} {client['last_name']}"
            with connection.transaction():
                number = connection.execute("SELECT nextval('client_request.case_number_seq')").fetchone()[0]
                connection.execute(
                    "INSERT INTO request_case (id, case_number, category, client_name, client_ref, details, status, "
                    "assigned_agent_id, assigned_user_id, version, created_at, updated_at, source, client_email, subject, "
                    "category_needs_review) VALUES (%s, %s, %s, %s, %s, %s, 'NEW', %s, %s, 0, %s, %s, 'MANUAL', %s, %s, false)",
                    (case_id, f"CASE-{now.year}-{number}", category, name, str(client["client_id"]), details,
                     subject, agent_id, now, now, client["email_normalized"], title))
                connection.execute(
                    "INSERT INTO case_event (id, case_id, event_type, actor_id, to_status, occurred_at) "
                    "VALUES (%s, %s, 'CREATED', %s, 'NEW', %s)", (demo_id("case-event", case_id), case_id, subject, now))
                for position, code in enumerate(REQUIREMENTS[category]):
                    connection.execute(
                        "INSERT INTO case_requirement (id, case_id, code, position, status) VALUES (%s, %s, %s, %s, 'PENDING')",
                        (demo_id("requirement", case_id, code), case_id, code, position))
            created += 1
    return created


def link_case_users(connection, users_with_subjects):
    """Record each case's agent by User Management id beside their Cognito subject; returns how many were linked.

    User Management is another database, so the case service's migration cannot do this. Only unlinked cases are
    touched, one agent at a time, so a rerun picks up where a failed one stopped and an agent's later cases.
    """
    connection.execute("SET search_path TO client_request")
    linked = 0
    for user_id, subject in users_with_subjects:
        if subject:
            linked += connection.execute(
                "UPDATE request_case SET assigned_user_id = %s WHERE assigned_agent_id = %s AND assigned_user_id IS NULL",
                (user_id, subject)).rowcount
    return linked


def roster(connection, legal_entity):
    """Active demo accounts with a seeded history, for the simulator to emit new transactions on."""
    rows = connection.execute(
        "SELECT DISTINCT a.client_id, a.account_id FROM client_management.bank_account a "
        "JOIN client_management.bank_transaction t ON t.account_id = a.account_id AND t.client_id = a.client_id "
        "WHERE a.legal_entity_id = %s AND a.deleted_at IS NULL AND a.account_status = 'Active' "
        "AND t.source_system = %s ORDER BY a.account_id", (legal_entity, SOURCE_SYSTEM)).fetchall()
    return {"legalEntityId": legal_entity,
            "accounts": [{"clientId": str(client), "accountId": str(account)} for client, account in rows]}


def publish_roster(document, secret_id):
    """Store the roster where the simulator reads it. Skipped when no secret is configured."""
    if not secret_id:
        return False
    import boto3
    boto3.client("secretsmanager", region_name=os.environ.get("AWS_REGION")).put_secret_value(
        SecretId=secret_id, SecretString=json.dumps(document, separators=(",", ":")))
    return True


def ensure_oauth_secret(secret_id):
    """Give the simulator and Client Management one shared client secret, replacing Terraform's placeholder once."""
    if not secret_id:
        return False
    import boto3
    import secrets
    client = boto3.client("secretsmanager", region_name=os.environ.get("AWS_REGION"))
    current = json.loads(client.get_secret_value(SecretId=secret_id)["SecretString"])
    if current.get("client_secret") != "pending-seed":
        return False
    client.put_secret_value(SecretId=secret_id, SecretString=json.dumps(
        {"client_id": current["client_id"], "client_secret": secrets.token_urlsafe(32)}))
    return True


def connect(database):
    return psycopg.connect(host=os.environ["DB_HOST"], port=os.environ.get("PGPORT", "5432"), dbname=database,
        user=os.environ["ADMIN_USERNAME"], password=os.environ["ADMIN_PASSWORD"],
        sslmode=os.environ.get("DB_SSLMODE", "require"), connect_timeout=15, autocommit=True)


def agents():
    """(id, Cognito subject) for every Agent in a stable order, including invited Agents not signed in yet."""
    with connect("user_management") as connection:
        return [(str(found), subject) for (found, subject) in connection.execute(
            "SELECT id, cognito_sub FROM user_management.crm_user WHERE role = 'AGENT' AND status IN ('PENDING', 'ACTIVE') "
            "ORDER BY created_at, id").fetchall()]


def subjects():
    """(id, Cognito subject) for every user who has signed in, whatever their role or status now."""
    with connect("user_management") as connection:
        return [(str(found), subject) for (found, subject) in connection.execute(
            "SELECT id, cognito_sub FROM user_management.crm_user WHERE cognito_sub IS NOT NULL ORDER BY id").fetchall()]


def main():
    found = agents()
    if not found:
        print("No Agent accounts yet; nothing to seed.")
        return 0
    now = datetime.now(timezone.utc)
    with connect("client_management") as connection:
        seeded = seed(connection, [agent for agent, _ in found], os.environ.get("LEGAL_ENTITY_ID", "sg"), now)
        document = roster(connection, os.environ.get("LEGAL_ENTITY_ID", "sg"))
    print(f"Demo data: {seeded} Agent(s) seeded, {len(found) - seeded} already had it.")
    try:
        if ensure_oauth_secret(os.environ.get("SIMULATOR_OAUTH_SECRET_ID")):
            print("Simulator credentials generated.")
        if publish_roster(document, os.environ.get("SIMULATOR_ROSTER_SECRET_ID")):
            print(f"Simulator roster: {len(document['accounts'])} account(s) published.")
    except Exception as error:  # The demo data is already in place; the simulator just keeps its last roster.
        print(f"Warning: the simulator roster was not published ({error}).", flush=True)
    with connect("client_request_case_management") as connection:
        cases = seed_cases(connection, found, now)
        linked = link_case_users(connection, subjects())
        # Zero here on every environment is when the case service can stop reading assigned_agent_id.
        unlinked = connection.execute("SELECT count(*) FROM client_request.request_case WHERE assigned_user_id IS NULL").fetchone()[0]
    print(f"Cases linked to their agent's user id: {linked} now, {unlinked} still unlinked.")
    waiting = sum(1 for _, subject in found if not subject)
    print(f"Demo cases: {cases} created" + (f"; {waiting} Agent(s) get theirs after first sign-in." if waiting else "."))
    return 0


if __name__ == "__main__":
    sys.exit(main())

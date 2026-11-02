"""Dev-only demo data: fake Singapore clients, accounts, transactions, notes and cases for every Agent.

Runs as an ECS task after staff seeding on dev Start, Resume and Deploy. Each Agent gets 25 clients:
five with problems planted for dispute cases, and twenty everyday relationships with six months of
banking, birthdays and bank anniversaries spread through the year, pinned facts, and notes with
remind-me dates for Client Memory. Rows have fixed ids and are only added when missing, so a run tops
up Agents seeded before and repeats add nothing; demo notes nobody has changed are re-dated each run so
Client Memory always has something overdue, due today and due this week. Transactions use
source_system DEMO, and client emails use the reserved example.com domain, so demo rows are easy to tell
from real ones. ECS injects the admin credentials, as for provision.py.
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
IMPORTER_ROLE = "crm_client_importer"
SGT = timezone(timedelta(hours=8))
HISTORY_DAYS = 180
RELATIONSHIP_CLIENTS = 20

NAMES = [
    ("Wei Ming", "Tan", "MALE"), ("Mei Ling", "Lim", "FEMALE"), ("Arjun", "Pillai", "MALE"),
    ("Hui Min", "Ng", "FEMALE"), ("Jun Jie", "Wong", "MALE"), ("Priya", "Nair", "FEMALE"),
    ("Muhammad Faiz", "Ismail", "MALE"), ("Xin Yi", "Chua", "FEMALE"), ("Kumar", "Subramaniam", "MALE"),
    ("Shu Fen", "Goh", "FEMALE"), ("Daniel", "Lee", "MALE"), ("Nur Aisyah", "Hamid", "FEMALE"),
    ("Kai Wen", "Teo", "MALE"), ("Rachel", "Koh", "FEMALE"), ("Ravi", "Menon", "MALE"),
    ("Siew Ling", "Ong", "FEMALE"), ("Hafiz", "Rahman", "MALE"), ("Jia Hui", "Lau", "FEMALE"),
    ("Benjamin", "Yeo", "MALE"), ("Kavitha", "Raj", "FEMALE"), ("Zhi Hao", "Chen", "MALE"),
    ("Farah", "Aziz", "FEMALE"), ("Marcus", "Low", "MALE"), ("Yi Ting", "Ho", "FEMALE"),
    ("Suresh", "Kumar", "MALE"), ("Amanda", "Sim", "FEMALE"), ("Jun Hao", "Phua", "MALE"),
    ("Siti", "Rahim", "FEMALE"), ("Gabriel", "Tay", "MALE"), ("Li Ting", "Quek", "FEMALE"),
    ("Arif", "Hassan", "MALE"), ("Michelle", "Toh", "FEMALE"), ("Wei Jie", "Seah", "MALE"),
    ("Deepa", "Krishnan", "FEMALE"), ("Ethan", "Ang", "MALE"), ("Hui Wen", "Kwek", "FEMALE"),
    ("Zainal", "Abidin", "MALE"), ("Clara", "Fong", "FEMALE"), ("Ming Hui", "Soh", "MALE"),
    ("Anita", "Pereira", "FEMALE"), ("Joel", "Lim", "MALE"),
]
ADDRESSES = [
    ("Blk 216 Ang Mo Kio Avenue 1 #08-112", "560216"), ("10 Tampines Central 1 #14-03", "529536"),
    ("Blk 305 Bukit Batok Street 31 #05-221", "650305"), ("18 Marina Gardens Drive #22-07", "018953"),
    ("Blk 642 Jurong West Street 61 #11-58", "640642"), ("25 Holland Grove Road", "278802"),
    ("Blk 118 Bedok North Road #03-45", "460118"), ("8 Sengkang East Way #09-16", "548595"),
]
BRANCHES = ["SG-CBD-01", "SG-AMK-02", "SG-TPN-03", "SG-JUR-04"]

# One planted problem per client slot, for dispute and enquiry cases, then everyday relationships.
SCENARIOS = ["duplicate-charge", "unrecognised-withdrawal", "failed-then-charged", "stuck-pending", "new-client"]
SLOTS = SCENARIOS + ["relationship"] * RELATIONSHIP_CLIENTS

# Things an Agent pins about a client: short, as a pinned note must be.
FACTS = [
    ("PREFERENCE", "Prefers WhatsApp after 7pm"), ("PREFERENCE", "Likes short, friendly emails"),
    ("PREFERENCE", "Prefers branch visits on Saturdays"), ("PREFERENCE", "Call, never email, about money"),
    ("FAMILY", "Daughter studying at NUS"), ("FAMILY", "Two kids in primary school"), ("FAMILY", "Looks after elderly mother"),
    ("FAMILY", "Recently married"), ("PERSONAL", "Runs a hawker stall in Tiong Bahru"), ("PERSONAL", "Retired teacher"),
    ("PERSONAL", "Keen golfer, plays most Sundays"), ("PERSONAL", "Travels to Japan every December"),
    ("FOLLOW_UP", "Saving for a 4-room HDB flat"), ("FOLLOW_UP", "Fixed deposit renews every June"),
]
# Notes with a remind-me date, as Client Memory saves them: days from today, kind and text.
DATED_NOTES = [
    (-6, "FOLLOW_UP", "I promised: send the home loan repricing comparison."),
    (-3, "FAMILY", "Son starts National Service soon. Ask how the family is coping."),
    (-1, "FOLLOW_UP", "I promised: call back about the travel insurance claim."),
    (0, "FOLLOW_UP", "Fixed deposit matures this week. Share the new 12-month rates."),
    (0, "PERSONAL", "Ask how the knee surgery went."),
    (1, "FAMILY", "Daughter's wedding next month. Congratulate and ask about plans."),
    (2, "FOLLOW_UP", "I promised: send the education savings plan brochure."),
    (3, "PERSONAL", "Back from the Japan trip. Ask about the travel card spending."),
    (5, "FOLLOW_UP", "Insurance policy renewal due. Review the cover together."),
    (6, "FAMILY", "Grandson's first birthday. Send a short note."),
    (9, "FOLLOW_UP", "Thinking about refinancing the car loan. Prepare options."),
    (13, "PERSONAL", "Retiring at the end of the quarter. Talk about CPF payouts."),
    (20, "FOLLOW_UP", "I promised: review the investment portfolio together."),
    (27, "FAMILY", "Moving to a new flat. Check the address and GIRO details."),
]


def demo_id(*parts):
    return uuid.uuid5(NAMESPACE, ":".join(str(part) for part in parts))


def money(value):
    return Decimal(value).quantize(Decimal("0.01"))


def month_day(day, year):
    """The same day in another year; 29 February becomes the 28th where it does not exist."""
    try:
        return day.replace(year=year)
    except ValueError:
        return day.replace(year=year, day=28)


def born(agent_index, slot, rng, now):
    """Birthdays spread through the year, so the calendar always has some coming up. At first seeding a
    few land in the next weeks, two of them a 55th and a 65th."""
    today = now.astimezone(SGT).date()
    soon = {5: (2, 41), 6: (8, 55), 7: (5, 36), 8: (20, 65), 9: (12, 48)}
    if slot in soon:
        days, age = soon[slot]
        day = today + timedelta(days=days)
        return month_day(day, day.year - age)
    day_of_year = (slot * 365 // len(SLOTS) + agent_index * 11) % 365
    return month_day(date(2001, 1, 1) + timedelta(days=day_of_year), rng.randint(1958, 2001))


def joined(agent_index, slot, rng, now):
    """When the client joined: anniversaries spread through the year, two of them in the coming week."""
    today = now.astimezone(SGT).date()
    soon = {10: (3, 5), 11: (6, 10)}
    if slot in soon:
        days, years = soon[slot]
        day = today + timedelta(days=days)
        return datetime.combine(month_day(day, day.year - years), time(10, 0), SGT).astimezone(timezone.utc)
    return now - timedelta(days=rng.randint(400, 3000), hours=rng.randint(0, 23))


def agent_dataset(agent_id, agent_index, now):
    """Rows for one Agent's demo clients. Pure: the same Agent and time give the same rows."""
    agent = str(agent_id).lower()
    # A hash of the whole id, so Agents whose ids share a prefix still get distinct emails.
    suffix = demo_id("suffix", agent).hex[:8]
    clients, accounts, transactions = [], [], []
    for slot, scenario in enumerate(SLOTS):
        rng = random.Random(f"{agent}:{slot}")
        # Consecutive names, so one Agent never has two clients of the same name.
        first, last, gender = NAMES[(agent_index * len(SLOTS) + slot) % len(NAMES)]
        street, postal = ADDRESSES[rng.randrange(len(ADDRESSES))]
        client_id = demo_id("client", agent, slot)
        active = scenario != "new-client"
        created = joined(agent_index, slot, rng, now) if active else now - timedelta(days=2)
        clients.append(dict(
            record_id=demo_id("record", agent, slot), client_id=client_id, owning_agent_id=agent,
            first_name=first, last_name=last, gender=gender,
            date_of_birth=born(agent_index, slot, rng, now),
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


def spend(rng, low, high):
    return f"{rng.randint(low, high)}.{rng.randint(0, 99):02d}"


def everyday_activity(rng, savings, checking, now):
    """Six months of a working life: salary on the 25th, bills by GIRO early each month, groceries twice a
    week, meals and transport most days, some shopping, and now and then a big purchase or a refund."""
    rows = []
    today = now.astimezone(SGT).date()
    salary = rng.randint(4200, 9800)
    for day_offset in range(HISTORY_DAYS, 0, -1):
        day = today - timedelta(days=day_offset)
        if day.day == 25:
            rows.append(row(savings, "DEPOSIT", salary, at(day, 9, 0)))
            rows.append(row(savings, "WITHDRAWAL", 1500, at(day, 9, 5)))
            rows.append(row(checking, "DEPOSIT", 1500, at(day, 9, 5)))
        if day.day == 1:
            rows.append(row(checking, "WITHDRAWAL", spend(rng, 60, 180), at(day, 6, 0)))
        if day.day == 3:
            rows.append(row(checking, "WITHDRAWAL", spend(rng, 85, 140), at(day, 7, 30)))
        if day.day == 5:
            rows.append(row(checking, "WITHDRAWAL", spend(rng, 35, 95), at(day, 6, 10)))
        if day.day == 12:
            rows.append(row(savings, "WITHDRAWAL", spend(rng, 80, 300), at(day, 6, 20)))
        if day.weekday() in (2, 5):
            rows.append(row(checking, "WITHDRAWAL", spend(rng, 30, 160), at(day, rng.randint(10, 20), rng.randint(0, 59))))
        for _ in range(rng.choice([0, 1, 1, 2, 2])):
            rows.append(row(checking, "WITHDRAWAL", spend(rng, 4, 35), at(day, rng.randint(7, 21), rng.randint(0, 59))))
        if rng.random() < 0.25:
            rows.append(row(checking, "WITHDRAWAL", rng.choice([20, 30, 50]), at(day, rng.randint(7, 9), rng.randint(0, 59))))
        if day.weekday() == 6 and rng.random() < 0.6:
            rows.append(row(checking, "WITHDRAWAL", spend(rng, 20, 400), at(day, rng.randint(12, 20), rng.randint(0, 59))))
        if rng.random() < 0.02:
            rows.append(row(checking, "WITHDRAWAL", spend(rng, 300, 2500), at(day, rng.randint(11, 19), rng.randint(0, 59))))
        if rng.random() < 0.015:
            rows.append(row(checking, "DEPOSIT", spend(rng, 15, 250), at(day, rng.randint(9, 17), rng.randint(0, 59))))
    # The last day's spending has not settled yet.
    yesterday = today - timedelta(days=1)
    rows.append(row(checking, "WITHDRAWAL", spend(rng, 5, 60), at(yesterday, 20, 15), "PENDING"))
    return rows


def agent_notes(agent_id, agent_index, now):
    """Client Memory for one Agent's demo clients: pinned facts on most, and notes with remind-me dates
    spread from a week overdue to a month ahead. Pure: the same Agent and time give the same notes."""
    agent = str(agent_id).lower()
    today = now.astimezone(SGT).date()
    notes = []
    dated = 0
    for slot, scenario in enumerate(SLOTS):
        if scenario == "new-client":
            continue
        rng = random.Random(f"{agent}:{slot}:notes")
        client_id = demo_id("client", agent, slot)
        written = now - timedelta(days=rng.randint(10, 120))
        if rng.random() < 0.8:
            for kind, body in rng.sample(FACTS, rng.randint(1, 3)):
                notes.append(dict(note_id=demo_id("note", agent, slot, body), client_id=client_id, author_id=agent,
                                  body=body, kind=kind, pinned=True, remind_on=None, created_at=written, updated_at=written))
        if scenario == "relationship" and dated < len(DATED_NOTES):
            days, kind, body = DATED_NOTES[(dated + agent_index) % len(DATED_NOTES)]
            dated += 1
            created = now - timedelta(days=rng.randint(7, 40))
            notes.append(dict(note_id=demo_id("note", agent, slot, "dated"), client_id=client_id, author_id=agent,
                              body=body, kind=kind, pinned=False, remind_on=today + timedelta(days=days),
                              created_at=created, updated_at=created))
    return notes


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


NOTE_COLUMNS = ["note_id", "legal_entity_id", "client_id", "author_id", "body", "kind", "pinned", "remind_on",
                "created_at", "updated_at"]


def insert(table, columns):
    return (f"INSERT INTO client_management.{table} ({', '.join(columns)}) "
            f"VALUES ({', '.join('%(' + column + ')s' for column in columns)}) ON CONFLICT DO NOTHING")


# A demo note nobody has changed moves with today, so Client Memory always has something overdue, due today and
# due this week; one an Agent edited, deleted or marked done keeps what they did.
UPSERT_NOTE = (f"INSERT INTO client_management.client_note ({', '.join(NOTE_COLUMNS)}) "
               f"VALUES ({', '.join('%(' + column + ')s' for column in NOTE_COLUMNS)}) "
               "ON CONFLICT (note_id) DO UPDATE SET remind_on = EXCLUDED.remind_on "
               "WHERE client_note.remind_on IS NOT NULL AND client_note.deleted_at IS NULL "
               "AND client_note.updated_at = client_note.created_at AND client_note.record_version = 0")


def seed(connection, agent_ids, legal_entity, now):
    """Add whatever demo rows each Agent is missing; returns (clients added, notes written)."""
    added = notes_written = 0
    # The tables' triggers name other tables without a schema, as the service's own sessions do.
    connection.execute("SET search_path TO client_management")
    for index, agent_id in enumerate(agent_ids):
        clients, accounts, transactions = agent_dataset(agent_id, index, now)
        with connection.transaction():
            created = set()
            for client in clients:
                values = dict(client, legal_entity_id=legal_entity, city="Singapore", state="Singapore", country="Singapore")
                # A clash with an existing email or phone skips that client rather than failing the run.
                if connection.execute(insert("client", CLIENT_COLUMNS) + " RETURNING client_id", values).fetchone():
                    created.add(client["client_id"])
            with connection.cursor() as cursor:
                cursor.executemany(insert("bank_account", ACCOUNT_COLUMNS), [
                    dict(account, legal_entity_id=legal_entity, currency="SGD") for account in accounts if account["client_id"] in created])
                cursor.executemany(insert("bank_transaction", TRANSACTION_COLUMNS), [
                    dict(transaction, legal_entity_id=legal_entity, source_system=SOURCE_SYSTEM, currency="SGD")
                    for transaction in transactions if transaction["client_id"] in created])
            # Notes go on this Agent's demo clients that exist, whether added now or on an earlier run.
            owned = {found for (found,) in connection.execute(
                "SELECT client_id FROM client_management.client WHERE legal_entity_id = %s AND owning_agent_id = %s "
                "AND client_id = ANY(%s) AND deleted_at IS NULL",
                (legal_entity, str(agent_id).lower(), [c["client_id"] for c in clients])).fetchall()}
            notes = [dict(note, legal_entity_id=legal_entity) for note in agent_notes(agent_id, index, now) if note["client_id"] in owned]
            with connection.cursor() as cursor:
                cursor.executemany(UPSERT_NOTE, notes)
        added += len(created)
        notes_written += len(notes)
        if created:
            print(f"Added {len(created)} demo client(s) for Agent {agent_id}", flush=True)
    return added, notes_written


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
                    "assigned_user_id, version, created_at, updated_at, source, client_email, subject, category_needs_review) "
                    "VALUES (%s, %s, %s, %s, %s, %s, 'NEW', %s, 0, %s, %s, 'MANUAL', %s, %s, false)",
                    (case_id, f"CASE-{now.year}-{number}", category, name, str(client["client_id"]), details,
                     agent_id, now, now, client["email_normalized"], title))
                connection.execute(
                    "INSERT INTO case_event (id, case_id, event_type, actor_id, to_status, occurred_at) "
                    "VALUES (%s, %s, 'CREATED', %s, 'NEW', %s)", (demo_id("case-event", case_id), case_id, subject, now))
                for position, code in enumerate(REQUIREMENTS[category]):
                    connection.execute(
                        "INSERT INTO case_requirement (id, case_id, code, position, status) VALUES (%s, %s, %s, %s, 'PENDING')",
                        (demo_id("requirement", case_id, code), case_id, code, position))
            created += 1
    return created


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


def ensure_importer_login(connection, secret_id):
    """Let the import task log in as V12's crm_client_importer with the password kept in its secret.

    The password is made once; every run sets it on the role again, so a recreated database gets it
    back. Returns True when a new password was made.
    """
    if not secret_id:
        return False
    import boto3
    import secrets
    from psycopg import sql
    client = boto3.client("secretsmanager", region_name=os.environ.get("AWS_REGION"))
    stages = client.describe_secret(SecretId=secret_id).get("VersionIdsToStages", {}).values()
    created = not any("AWSCURRENT" in labels for labels in stages)
    password = secrets.token_urlsafe(48) if created else json.loads(
        client.get_secret_value(SecretId=secret_id)["SecretString"])["password"]
    found = connection.execute("SELECT rolsuper OR rolreplication OR rolbypassrls FROM pg_roles WHERE rolname = %s",
                               (IMPORTER_ROLE,)).fetchone()
    if found is None or found[0]:
        raise RuntimeError("The importer role is missing or holds a privileged attribute")
    role = sql.Identifier(IMPORTER_ROLE)
    connection.execute(sql.SQL("GRANT CONNECT ON DATABASE client_management TO {}").format(role))
    connection.execute(sql.SQL("ALTER ROLE {} WITH LOGIN PASSWORD {}").format(role, sql.Literal(password)))
    if created:
        client.put_secret_value(SecretId=secret_id, SecretString=json.dumps({"username": IMPORTER_ROLE, "password": password}))
    return created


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


def main():
    found = agents()
    if not found:
        print("No Agent accounts yet; nothing to seed.")
        return 0
    now = datetime.now(timezone.utc)
    with connect("client_management") as connection:
        added, notes = seed(connection, [agent for agent, _ in found], os.environ.get("LEGAL_ENTITY_ID", "sg"), now)
        document = roster(connection, os.environ.get("LEGAL_ENTITY_ID", "sg"))
    print(f"Demo data: {added} client(s) added across {len(found)} Agent(s); {notes} demo note(s) written or re-dated.")
    try:
        if ensure_oauth_secret(os.environ.get("SIMULATOR_OAUTH_SECRET_ID")):
            print("Simulator credentials generated.")
        if publish_roster(document, os.environ.get("SIMULATOR_ROSTER_SECRET_ID")):
            print(f"Simulator roster: {len(document['accounts'])} account(s) published.")
    except Exception as error:  # The demo data is already in place; the simulator just keeps its last roster.
        print(f"Warning: the simulator roster was not published ({error}).", flush=True)
    if os.environ.get("IMPORTER_DB_SECRET_ID"):
        try:
            with connect("client_management") as connection:
                if ensure_importer_login(connection, os.environ["IMPORTER_DB_SECRET_ID"]):
                    print("Import task login created.")
        except Exception as error:  # Its SQL carries a password, so print only the kind of error.
            print(f"Warning: the import task's login was not set up ({type(error).__name__}); "
                  "imports fail until the next deploy.", flush=True)
    with connect("client_request_case_management") as connection:
        cases = seed_cases(connection, found, now)
    waiting = sum(1 for _, subject in found if not subject)
    print(f"Demo cases: {cases} created" + (f"; {waiting} Agent(s) get theirs after first sign-in." if waiting else "."))
    return 0


if __name__ == "__main__":
    sys.exit(main())

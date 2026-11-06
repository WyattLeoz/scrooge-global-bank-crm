import importlib.util
import json
import re
import unittest
import uuid
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
from unittest.mock import MagicMock, patch

spec = importlib.util.spec_from_file_location("seed_demo", Path(__file__).resolve().parents[1] / "seed_demo.py")
seed_demo = importlib.util.module_from_spec(spec)
spec.loader.exec_module(seed_demo)

NOW = datetime(2026, 10, 22, 4, 0, tzinfo=timezone.utc)
AGENTS = [str(uuid.UUID(int=number * 7919 + 17)) for number in range(12)]


def everything():
    rows = [seed_demo.agent_dataset(agent, index, NOW) for index, agent in enumerate(AGENTS)]
    return ([c for r in rows for c in r[0]], [a for r in rows for a in r[1]], [t for r in rows for t in r[2]])


class AgentDatasetTest(unittest.TestCase):
    """Mirrors the CHECK and UNIQUE constraints of Client Management's V1, V5 and V6 migrations."""

    def test_clients_satisfy_the_client_table_rules(self):
        clients, _, _ = everything()
        for client in clients:
            self.assertTrue(2 <= len(client["first_name"]) <= 50 and 2 <= len(client["last_name"]) <= 50)
            self.assertTrue(5 <= len(client["address"]) <= 100)
            self.assertRegex(client["postal_code"], r"^[0-9]{6}$")
            self.assertRegex(client["phone_canonical"], r"^[+][0-9]{10,15}$")
            self.assertEqual(client["email_normalized"], client["email_normalized"].lower())
            self.assertRegex(client["email_normalized"], r"^.+@.+\..+$")
            self.assertTrue(client["email_normalized"].endswith("@example.com"))
            self.assertIn(client["gender"], {"MALE", "FEMALE", "NON_BINARY", "PREFER_NOT_TO_SAY"})
            self.assertGreaterEqual(client["updated_at"], client["created_at"])
            if client["lifecycle"] == "ACTIVE":
                self.assertEqual(client["verification_status"], "APPROVED")
                self.assertTrue(all(client[key] is not None for key in ("verified_by", "verified_at", "verified_profile_version")))
            else:
                self.assertEqual((client["lifecycle"], client["verification_status"]), ("INACTIVE", "UNVERIFIED"))
                self.assertTrue(all(client[key] is None for key in ("verified_by", "verified_at", "verified_profile_version")))

    def test_ids_emails_and_phones_are_unique_across_agents(self):
        clients, accounts, transactions = everything()
        for key in ("record_id", "client_id", "email_normalized", "phone_canonical"):
            self.assertEqual(len({c[key] for c in clients}), len(clients), key)
        self.assertEqual(len({a["account_id"] for a in accounts}), len(accounts))
        self.assertEqual(len({t["transaction_id"] for t in transactions}), len(transactions))
        self.assertEqual(len({t["bank_transaction_id"] for t in transactions}), len(transactions))

    def test_transactions_satisfy_the_transaction_table_rules(self):
        clients, accounts, transactions = everything()
        owner = {a["account_id"]: a["client_id"] for a in accounts}
        for transaction in transactions:
            self.assertEqual(owner[transaction["account_id"]], transaction["client_id"])
            self.assertIn(transaction["type"], {"DEPOSIT", "WITHDRAWAL"})
            self.assertIn(transaction["status"], {"COMPLETED", "PENDING", "FAILED"})
            self.assertGreater(transaction["amount"], 0)
            self.assertLessEqual(transaction["occurred_at"], transaction["imported_at"])
            if transaction["source_updated_at"] is not None:
                self.assertGreaterEqual(transaction["source_updated_at"], transaction["occurred_at"])
            self.assertTrue(re.fullmatch(r"DEMO-[0-9a-f]{8}-[0-9]{1,2}-[0-9]{4}", transaction["bank_transaction_id"]))

    def test_each_agent_gets_the_planted_problems(self):
        clients, _, transactions = seed_demo.agent_dataset(AGENTS[0], 0, NOW)
        by_client = {c["client_id"]: [t for t in transactions if t["client_id"] == c["client_id"]] for c in clients}
        duplicate, unrecognised, failed, pending, new = (by_client[c["client_id"]] for c in clients[:5])
        self.assertEqual(Counter(str(t["amount"]) for t in duplicate)["89.90"], 2)
        self.assertTrue(any(str(t["amount"]) == "2450.00" for t in unrecognised))
        self.assertEqual({t["status"] for t in failed if str(t["amount"]) == "156.40"}, {"FAILED", "COMPLETED"})
        self.assertTrue(any(t["status"] == "PENDING" and str(t["amount"]) == "320.00" for t in pending))
        self.assertEqual(new, [])
        self.assertTrue(all(len(by_client[c["client_id"]]) > 250 for c in clients[:4]))

    def test_each_agent_has_25_clients_with_distinct_names_and_six_months_of_banking(self):
        for index, agent in enumerate(AGENTS):
            clients, _, transactions = seed_demo.agent_dataset(agent, index, NOW)
            self.assertEqual(len(clients), 25)
            self.assertEqual(len({(c["first_name"], c["last_name"]) for c in clients}), 25)
            self.assertGreater(len(transactions), 24 * 250)
            oldest = min(t["occurred_at"] for t in transactions)
            self.assertGreater((NOW - oldest).days, 170)

    def test_the_calendar_has_birthdays_milestones_and_anniversaries_coming_up(self):
        clients, _, _ = seed_demo.agent_dataset(AGENTS[2], 2, NOW)
        today = NOW.astimezone(seed_demo.SGT).date()

        def next_on(day):
            this_year = seed_demo.month_day(day, today.year)
            return this_year if this_year >= today else seed_demo.month_day(day, today.year + 1)

        soon = [c for c in clients if (next_on(c["date_of_birth"]) - today).days <= 21]
        self.assertGreaterEqual(len(soon), 5)
        ages = {next_on(c["date_of_birth"]).year - c["date_of_birth"].year for c in soon}
        self.assertTrue({55, 65} <= ages)
        joined_soon = [c for c in clients if c["lifecycle"] == "ACTIVE"
                       and 0 < (next_on(c["created_at"].astimezone(seed_demo.SGT).date()) - today).days <= 7]
        self.assertGreaterEqual(len(joined_soon), 2)
        self.assertTrue(all(c["created_at"] <= NOW for c in clients))
        # Spread through the year, so birthdays keep coming once these dates have passed.
        self.assertGreaterEqual(len({c["date_of_birth"].month for c in clients}), 10)

    def test_the_same_agent_and_time_give_the_same_rows(self):
        self.assertEqual(seed_demo.agent_dataset(AGENTS[1], 1, NOW), seed_demo.agent_dataset(AGENTS[1], 1, NOW))
        self.assertTrue(all(c["owning_agent_id"] == AGENTS[1] for c in seed_demo.agent_dataset(AGENTS[1].upper(), 1, NOW)[0]))


if __name__ == "__main__":
    unittest.main()


class AgentNotesTest(unittest.TestCase):
    """Mirrors V25 and V26: pinned notes are short, kinds are known, and a note belongs to a client."""

    def test_notes_satisfy_the_note_table_and_service_rules(self):
        for index, agent in enumerate(AGENTS):
            clients, _, _ = seed_demo.agent_dataset(agent, index, NOW)
            ids = {c["client_id"] for c in clients}
            notes = seed_demo.agent_notes(agent, index, NOW)
            for note in notes:
                self.assertIn(note["client_id"], ids)
                self.assertIn(note["kind"], {"PERSONAL", "FAMILY", "PREFERENCE", "FOLLOW_UP"})
                self.assertTrue(note["body"].strip() and len(note["body"]) <= 2000)
                self.assertEqual(note["author_id"], agent.lower())
                self.assertEqual(note["created_at"], note["updated_at"])
                if note["pinned"]:
                    self.assertLessEqual(len(note["body"]), 160)
                    self.assertIsNone(note["remind_on"])
            pinned = Counter(n["client_id"] for n in notes if n["pinned"])
            self.assertLessEqual(max(pinned.values()), 3)
            self.assertGreaterEqual(len(pinned), 12)

    def test_note_ids_are_unique_and_stable(self):
        notes = [n for index, agent in enumerate(AGENTS) for n in seed_demo.agent_notes(agent, index, NOW)]
        self.assertEqual(len({n["note_id"] for n in notes}), len(notes))
        self.assertEqual(seed_demo.agent_notes(AGENTS[0], 0, NOW), seed_demo.agent_notes(AGENTS[0], 0, NOW))

    def test_client_memory_has_something_overdue_today_and_this_week(self):
        today = NOW.astimezone(seed_demo.SGT).date()
        for index, agent in enumerate(AGENTS):
            days = [(n["remind_on"] - today).days for n in seed_demo.agent_notes(agent, index, NOW) if n["remind_on"]]
            self.assertEqual(len(days), len(seed_demo.DATED_NOTES))
            self.assertTrue(any(d < 0 for d in days) and any(d == 0 for d in days) and any(0 < d <= 7 for d in days))
            promises = [n for n in seed_demo.agent_notes(agent, index, NOW) if n["body"].startswith("I promised:")]
            self.assertGreaterEqual(len(promises), 3)

    def test_untouched_demo_notes_are_re_dated_and_changed_ones_kept(self):
        sql = seed_demo.UPSERT_NOTE
        self.assertIn("ON CONFLICT (note_id) DO UPDATE SET remind_on = EXCLUDED.remind_on", sql)
        for guard in ("updated_at = client_note.created_at", "deleted_at IS NULL", "record_version = 0", "remind_on IS NOT NULL"):
            self.assertIn(guard, sql)


class DemoCasesTest(unittest.TestCase):
    ENUM = Path(__file__).resolve().parents[3] / (
        "services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/RequirementCode.java")

    def test_checklists_match_the_case_service(self):
        found = {}
        for code, category in re.findall(r"^\s+([A-Z_]+)\(RequestCategory\.([A-Z_]+),", self.ENUM.read_text(), re.M):
            found.setdefault(category, []).append(code)
        for category, codes in seed_demo.REQUIREMENTS.items():
            self.assertEqual(codes, found.get(category, []), category)

    def test_every_case_points_at_a_demo_client_and_a_known_category(self):
        clients, _, _ = seed_demo.agent_dataset(AGENTS[0], 0, NOW)
        for key, slot, category, title, details in seed_demo.CASES:
            self.assertIn(category, seed_demo.REQUIREMENTS)
            self.assertLess(slot, len(clients))
            self.assertTrue(title and details)
        self.assertEqual(len({key for key, *_ in seed_demo.CASES}), len(seed_demo.CASES))


class RosterTest(unittest.TestCase):
    class Connection:
        def __init__(self, rows):
            self.rows, self.queries = rows, []

        def execute(self, query, parameters):
            self.queries.append((query, parameters))
            return self

        def fetchall(self):
            return self.rows

    def test_roster_lists_active_demo_accounts_as_strings(self):
        client, account = uuid.UUID(int=1), uuid.UUID(int=2)
        connection = self.Connection([(client, account)])
        document = seed_demo.roster(connection, "sg", [account])
        self.assertEqual(document, {"legalEntityId": "sg", "accounts": [{"clientId": str(client), "accountId": str(account)}]})
        self.assertEqual(connection.queries[0][1], ("sg", [account]))
        for condition in ("deleted_at IS NULL", "account_id = ANY(%s)", "account_status = 'Active'"):
            self.assertIn(condition, connection.queries[0][0])

    def test_roster_finds_accounts_by_demo_id_not_by_transaction_source(self):
        # History now arrives through the import, so the roster must not wait for it.
        connection = self.Connection([])
        seed_demo.roster(connection, "sg", [uuid.UUID(int=2)])
        self.assertNotIn("source_system", connection.queries[0][0])
        self.assertNotIn("bank_transaction", connection.queries[0][0])
        ids = seed_demo.demo_account_ids(AGENTS[:2], NOW)
        self.assertEqual(ids, [a["account_id"] for i, agent in enumerate(AGENTS[:2]) for a in seed_demo.agent_dataset(agent, i, NOW)[1]])

    def test_publishing_is_skipped_without_a_roster_key(self):
        s3 = MagicMock()
        self.assertFalse(seed_demo.publish_roster(s3, "bank-files", None, {"legalEntityId": "sg", "accounts": []}))
        self.assertFalse(seed_demo.publish_roster(s3, "bank-files", "", {"legalEntityId": "sg", "accounts": []}))
        s3.put_object.assert_not_called()

    def test_the_roster_is_written_to_its_object_whatever_its_size(self):
        # Thousands of accounts: more than a secret's 64 KB holds.
        document = {"legalEntityId": "sg", "accounts": [{"clientId": str(uuid.UUID(int=n)), "accountId": str(uuid.UUID(int=n + 1))} for n in range(5000)]}
        s3 = MagicMock()
        self.assertTrue(seed_demo.publish_roster(s3, "bank-files", "roster/core-banking-roster.json", document))
        call = s3.put_object.call_args.kwargs
        self.assertEqual((call["Bucket"], call["Key"], call["ContentType"]), ("bank-files", "roster/core-banking-roster.json", "application/json"))
        self.assertGreater(len(call["Body"]), 64 * 1024)
        self.assertEqual(json.loads(call["Body"]), document)

    def test_no_core_banking_credentials_are_generated(self):
        self.assertFalse(hasattr(seed_demo, "ensure_oauth_secret"))

    @staticmethod
    def importer_role(attributes):
        connection = MagicMock()
        connection.execute.return_value.fetchone.return_value = attributes
        return connection

    def test_importer_login_is_made_once_then_set_again_from_its_secret(self):
        client = MagicMock()
        client.describe_secret.return_value = {"VersionIdsToStages": {}}
        first = self.importer_role((False,))
        with patch("boto3.client", return_value=client):
            self.assertTrue(seed_demo.ensure_importer_login(first, "arn:importer"))
            stored = json.loads(client.put_secret_value.call_args.kwargs["SecretString"])
            self.assertEqual(stored["username"], "crm_client_importer")
            self.assertIn(stored["password"], repr(first.execute.call_args_list[-1].args[0]))

            client.describe_secret.return_value = {"VersionIdsToStages": {"v1": ["AWSCURRENT"]}}
            client.get_secret_value.return_value = {"SecretString": json.dumps(stored)}
            client.put_secret_value.reset_mock()
            again = self.importer_role((False,))
            self.assertFalse(seed_demo.ensure_importer_login(again, "arn:importer"))
            client.put_secret_value.assert_not_called()
            alter = repr(again.execute.call_args_list[-1].args[0])
            self.assertIn("LOGIN", alter)
            self.assertIn(stored["password"], alter)

    def test_importer_login_refuses_a_missing_or_privileged_role(self):
        client = MagicMock()
        client.describe_secret.return_value = {"VersionIdsToStages": {}}
        with patch("boto3.client", return_value=client):
            for attributes in (None, (True,)):
                with self.assertRaises(RuntimeError):
                    seed_demo.ensure_importer_login(self.importer_role(attributes), "arn:importer")
        client.put_secret_value.assert_not_called()

    def test_importer_login_is_skipped_without_a_secret(self):
        self.assertFalse(seed_demo.ensure_importer_login(MagicMock(), None))


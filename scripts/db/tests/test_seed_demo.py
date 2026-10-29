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
            self.assertTrue(re.fullmatch(r"DEMO-[0-9a-f]{8}-[0-4]-[0-9]{4}", transaction["bank_transaction_id"]))

    def test_each_agent_gets_the_planted_problems(self):
        clients, _, transactions = seed_demo.agent_dataset(AGENTS[0], 0, NOW)
        by_client = {c["client_id"]: [t for t in transactions if t["client_id"] == c["client_id"]] for c in clients}
        duplicate, unrecognised, failed, pending, new = (by_client[c["client_id"]] for c in clients)
        self.assertEqual(Counter(str(t["amount"]) for t in duplicate)["89.90"], 2)
        self.assertTrue(any(str(t["amount"]) == "2450.00" for t in unrecognised))
        self.assertEqual({t["status"] for t in failed if str(t["amount"]) == "156.40"}, {"FAILED", "COMPLETED"})
        self.assertTrue(any(t["status"] == "PENDING" and str(t["amount"]) == "320.00" for t in pending))
        self.assertEqual(new, [])
        self.assertTrue(all(len(by_client[c["client_id"]]) > 30 for c in clients[:4]))

    def test_the_same_agent_and_time_give_the_same_rows(self):
        self.assertEqual(seed_demo.agent_dataset(AGENTS[1], 1, NOW), seed_demo.agent_dataset(AGENTS[1], 1, NOW))
        self.assertTrue(all(c["owning_agent_id"] == AGENTS[1] for c in seed_demo.agent_dataset(AGENTS[1].upper(), 1, NOW)[0]))


if __name__ == "__main__":
    unittest.main()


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


class LinkCaseUsersTest(unittest.TestCase):
    def test_only_unlinked_cases_of_signed_in_users_are_linked(self):
        connection = MagicMock()
        connection.execute.return_value.rowcount = 3
        linked = seed_demo.link_case_users(connection, [(AGENTS[0], "subject-0"), (AGENTS[1], None)])
        self.assertEqual(3, linked)
        update = [c for c in connection.execute.call_args_list if c.args[0].startswith("UPDATE")]
        self.assertEqual(1, len(update))
        self.assertIn("assigned_user_id IS NULL", update[0].args[0])
        self.assertEqual((AGENTS[0], "subject-0"), update[0].args[1])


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
        document = seed_demo.roster(connection, "sg")
        self.assertEqual(document, {"legalEntityId": "sg", "accounts": [{"clientId": str(client), "accountId": str(account)}]})
        self.assertEqual(connection.queries[0][1], ("sg", "DEMO"))
        self.assertIn("deleted_at IS NULL", connection.queries[0][0])

    def test_publishing_is_skipped_without_a_secret(self):
        self.assertFalse(seed_demo.publish_roster({"legalEntityId": "sg", "accounts": []}, None))
        self.assertFalse(seed_demo.publish_roster({"legalEntityId": "sg", "accounts": []}, ""))

    def test_oauth_secret_is_generated_once_and_only_over_the_placeholder(self):
        client = MagicMock()
        client.get_secret_value.return_value = {"SecretString": '{"client_id":"core-banking-client","client_secret":"pending-seed"}'}
        with patch("boto3.client", return_value=client):
            self.assertTrue(seed_demo.ensure_oauth_secret("arn:oauth"))
            stored = json.loads(client.put_secret_value.call_args.kwargs["SecretString"])
            self.assertEqual(stored["client_id"], "core-banking-client")
            self.assertNotEqual(stored["client_secret"], "pending-seed")
            client.get_secret_value.return_value = {"SecretString": json.dumps(stored)}
            client.put_secret_value.reset_mock()
            self.assertFalse(seed_demo.ensure_oauth_secret("arn:oauth"))
            client.put_secret_value.assert_not_called()

    def test_oauth_secret_is_skipped_without_a_secret(self):
        self.assertFalse(seed_demo.ensure_oauth_secret(None))


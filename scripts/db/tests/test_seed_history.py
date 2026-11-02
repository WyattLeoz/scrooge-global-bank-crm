"""Demo NRICs match Client Management byte for byte, and demo history goes through the bank-file import."""
import base64
import hashlib
import importlib.util
import io
import json
import os
import re
import sys
import unittest
import uuid
from contextlib import redirect_stderr, redirect_stdout
from datetime import datetime, timezone
from pathlib import Path
from unittest.mock import MagicMock, patch

spec = importlib.util.spec_from_file_location("seed_demo", Path(__file__).resolve().parents[1] / "seed_demo.py")
seed_demo = importlib.util.module_from_spec(spec)
spec.loader.exec_module(seed_demo)

ROOT = Path(__file__).resolve().parents[3]
VECTORS = json.loads((ROOT / "services/client-management/src/test/resources/nric-vectors.json").read_text())
NOW = datetime(2026, 10, 22, 4, 0, tzinfo=timezone.utc)
AGENTS = [str(uuid.UUID(int=number * 7919 + 17)) for number in range(12)]
KEYS = seed_demo.NricKeys(base64.b64decode(VECTORS["encryptionKey"]), base64.b64decode(VECTORS["indexKey"]),
                          VECTORS["encryptionKeyId"])


class SharedVectorTest(unittest.TestCase):
    """The same vectors Client Management's NricProtectorTest reproduces."""

    def test_ciphertext_hmac_and_last4_match_java(self):
        for vector in VECTORS["vectors"]:
            with self.subTest(nric=vector["nric"], entity=vector["legalEntityId"]):
                nric = seed_demo.normalise_nric(vector["input"])
                self.assertEqual(nric, vector["nric"])
                self.assertTrue(seed_demo.valid_nric(nric))
                self.assertEqual(seed_demo.nric_aad(vector["legalEntityId"], vector["clientId"]).decode(), vector["aad"])
                columns = seed_demo.protect_nric(nric, vector["legalEntityId"], vector["clientId"], KEYS,
                                                 iv=bytes.fromhex(vector["iv"]))
                self.assertEqual(columns["nric_ciphertext"].hex(), vector["ciphertext"])
                self.assertEqual(columns["nric_hmac"], vector["hmac"])
                self.assertEqual(columns["nric_last4"], vector["last4"])
                self.assertEqual(columns["nric_key_id"], VECTORS["encryptionKeyId"])

    def test_invalid_values_are_rejected(self):
        for value in VECTORS["invalid"]:
            with self.subTest(value=value):
                self.assertFalse(seed_demo.valid_nric(seed_demo.normalise_nric(value)))

    def test_a_random_iv_still_decrypts_only_with_the_rows_aad(self):
        from cryptography.exceptions import InvalidTag
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        columns = seed_demo.protect_nric("S1234567D", "sg", "client-1", KEYS)
        stored = columns["nric_ciphertext"]
        self.assertEqual(len(stored), 12 + 9 + 16)
        self.assertEqual(AESGCM(KEYS.encryption).decrypt(stored[:12], stored[12:], b"client-nric:v1:sg:client-1"), b"S1234567D")
        with self.assertRaises(InvalidTag):
            AESGCM(KEYS.encryption).decrypt(stored[:12], stored[12:], b"client-nric:v1:sg:client-2")

    def test_keys_come_from_the_task_environment(self):
        environment = {"CLIENT_CRYPTO_KEY": VECTORS["encryptionKey"], "NRIC_INDEX_KEY": VECTORS["indexKey"], "CRYPTO_KEY_ID": "dev-v1"}
        self.assertEqual(seed_demo.keys_from_environment(environment), KEYS._replace(key_id="dev-v1"))
        with self.assertRaisesRegex(RuntimeError, "NRIC_INDEX_KEY"):
            seed_demo.keys_from_environment(dict(environment, NRIC_INDEX_KEY=""))
        with self.assertRaisesRegex(RuntimeError, "32 bytes"):
            seed_demo.keys_from_environment(dict(environment, CLIENT_CRYPTO_KEY=base64.b64encode(b"short").decode()))


class DemoNricTest(unittest.TestCase):
    def test_every_demo_nric_is_valid_and_unique_per_agent(self):
        for index, agent in enumerate(AGENTS):
            clients = seed_demo.agent_dataset(agent, index, NOW)[0]
            nrics = seed_demo.agent_nrics(clients)
            self.assertEqual(len(set(nrics.values())), len(clients))
            for client in clients:
                value = nrics[client["client_id"]]
                self.assertRegex(value, r"^[ST][0-9]{7}[A-Z]$")
                self.assertTrue(seed_demo.valid_nric(value), value)
                born = client["date_of_birth"]
                self.assertEqual(value[0], "T" if born.year >= 2000 else "S")
                if born.year >= 1968:
                    self.assertEqual(value[1:3], f"{born.year % 100:02d}")

    def test_demo_nrics_are_stable_and_step_past_a_clash(self):
        client = seed_demo.agent_dataset(AGENTS[0], 0, NOW)[0][7]
        first = seed_demo.assign_nric(client, lambda value: False)
        self.assertEqual(first, seed_demo.demo_nric(client["client_id"], client["date_of_birth"]))
        second = seed_demo.assign_nric(client, lambda value: value == first)
        self.assertNotEqual(second, first)
        self.assertTrue(seed_demo.valid_nric(second))

    def test_check_letters_match_the_published_examples(self):
        for value in ("S1234567D", "T1234567J", "F1234567N", "G1234567X", "M1234567K"):
            self.assertEqual(seed_demo.nric_check_letter(value[0], value[1:8]), value[8])


class BackfillTest(unittest.TestCase):
    class Connection:
        """Answers the backfill's three queries from an in-memory table."""

        def __init__(self, rows):
            self.rows, self.updates = rows, []

        def execute(self, query, parameters):
            result = MagicMock()
            if query.startswith("SELECT client_id"):
                entity, ids = parameters
                result.fetchall.return_value = [(cid,) for cid, row in self.rows.items() if cid in ids and row is None]
            elif query.startswith("SELECT 1"):
                result.fetchone.return_value = (1,) if parameters[1] in self.rows.values() else None
            else:
                self.updates.append(parameters)
                result.rowcount = 1
                self.rows[parameters["client_id"]] = parameters["nric_hmac"]
            return result

    def test_only_demo_clients_without_an_nric_are_filled(self):
        clients = seed_demo.agent_dataset(AGENTS[0], 0, NOW)[0]
        rows = {client["client_id"]: None for client in clients}
        kept = clients[3]["client_id"]
        rows[kept] = "a" * 64  # An Agent already entered this client's NRIC.
        rows[uuid.uuid4()] = None  # Not a demo client: never touched.
        connection = self.Connection(rows)
        written = seed_demo.backfill_nrics(connection, clients, "sg", KEYS, set())
        self.assertEqual(written, len(clients) - 1)
        self.assertNotIn(kept, [update["client_id"] for update in connection.updates])
        for update in connection.updates:
            self.assertRegex(update["nric_hmac"], r"^[0-9a-f]{64}$")
            self.assertRegex(update["nric_last4"], r"^[0-9]{3}[A-Z]$")
            self.assertEqual(update["nric_key_id"], KEYS.key_id)
        self.assertEqual(seed_demo.backfill_nrics(connection, clients, "sg", KEYS, set()), 0)

    def test_an_nric_already_in_the_legal_entity_is_stepped_past(self):
        clients = seed_demo.agent_dataset(AGENTS[0], 0, NOW)[0][:1]
        clash = seed_demo.nric_hmac(seed_demo.demo_nric(clients[0]["client_id"], clients[0]["date_of_birth"]), "sg", KEYS.index)
        connection = self.Connection({clients[0]["client_id"]: None, uuid.uuid4(): clash})
        seed_demo.backfill_nrics(connection, clients, "sg", KEYS, set())
        self.assertNotEqual(connection.updates[0]["nric_hmac"], clash)

    def test_the_update_never_overwrites_an_nric(self):
        connection = self.Connection({})
        connection.rows = {}
        clients = seed_demo.agent_dataset(AGENTS[0], 0, NOW)[0][:1]
        connection.rows[clients[0]["client_id"]] = None
        captured = []
        original = connection.execute
        connection.execute = lambda query, parameters: (captured.append(query), original(query, parameters))[1]
        seed_demo.backfill_nrics(connection, clients, "sg", KEYS, set())
        update = [query for query in captured if query.startswith("UPDATE")][0]
        self.assertIn("AND nric_hmac IS NULL", update)


def parse(body):
    text = body.decode("utf-8")
    assert text.endswith("\n") and "\r" not in text
    return text.split("\n")[:-1]


class HistoryFileTest(unittest.TestCase):
    """Mirrors BankFileParser and SourceRecordValidator: CSV v1."""

    def setUp(self):
        self.transactions = seed_demo.agent_dataset(AGENTS[0], 0, NOW)[2]
        self.body = seed_demo.render_history(self.transactions, "sg")

    def test_the_file_passes_the_csv_v1_rules(self):
        lines = parse(self.body)
        self.assertEqual(lines[0], "bank_transaction_id,client_id,account_id,legal_entity_id,type,amount,currency,occurred_at,status,source_updated_at")
        self.assertEqual(lines[-1], f"TRAILER,{len(lines) - 2}")
        self.assertEqual(len(lines) - 2, len(self.transactions))
        self.assertLess(len(self.body), 10 * 1024 * 1024)
        self.assertLess(len(lines), 100_000)
        self.assertNotIn(b'"', self.body)
        for line in lines[1:-1]:
            fields = line.split(",")
            self.assertEqual(len(fields), 10)
            key, client, account, entity, kind, amount, currency, occurred, status, updated = fields
            self.assertRegex(key, r"^DEMO-[0-9a-f]{8}-[0-9]{1,2}-[0-9]{4}$")
            uuid.UUID(client), uuid.UUID(account)
            self.assertEqual((entity, currency), ("sg", "SGD"))
            self.assertIn(kind, {"DEPOSIT", "WITHDRAWAL"})
            self.assertIn(status, {"COMPLETED", "PENDING", "FAILED"})
            self.assertRegex(amount, r"^[0-9]+\.[0-9]{2}$")
            self.assertGreater(float(amount), 0)
            for value in (occurred, updated):
                self.assertRegex(value, r"^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$")
            self.assertGreaterEqual(updated, occurred)

    def test_the_header_is_the_one_the_synthetic_bank_and_the_parser_use(self):
        files = (ROOT / "services/client-management/simulator/files.py").read_text()
        self.assertEqual(re.search(r'^HEADER = "([^"]+)"', files, re.M).group(1), seed_demo.HISTORY_HEADER)
        validator = next((ROOT / "services/client-management/src/main/java").rglob("SourceRecordValidator.java")).read_text()
        constants = dict(re.findall(r'public static final String ([A-Z_]+) = "([a-z_]+)";', validator))
        order = re.search(r"FIELDS = List\.of\(([^)]*)\)", validator).group(1).replace("\n", " ")
        self.assertEqual(",".join(constants[name.strip()] for name in order.split(",")), seed_demo.HISTORY_HEADER)

    def test_pending_rows_carry_their_occurrence_time(self):
        pending = [line.split(",") for line in parse(self.body)[1:-1] if line.split(",")[8] == "PENDING"]
        self.assertTrue(pending)
        self.assertTrue(all(fields[9] == fields[7] for fields in pending))

    def test_same_agent_and_time_give_the_same_bytes(self):
        again = seed_demo.render_history(seed_demo.agent_dataset(AGENTS[0], 0, NOW)[2], "sg")
        self.assertEqual(hashlib.sha256(again).digest(), hashlib.sha256(self.body).digest())

    def test_an_unquotable_value_is_refused(self):
        row = dict(self.transactions[0], bank_transaction_id="DEMO,1")
        with self.assertRaises(ValueError):
            seed_demo.render_history([row], "sg")

    def test_the_name_sorts_before_and_never_matches_the_banks_files(self):
        name = seed_demo.history_name("0a1b2c3d", NOW)
        self.assertEqual(name, "demo-history_0a1b2c3d_2026-10-22.csv")
        self.assertTrue(re.fullmatch(r"demo-history_[0-9a-f]{8}_[0-9]{4}-[0-9]{2}-[0-9]{2}\.csv", name))
        self.assertFalse(name.startswith("transactions_"))
        self.assertLess(name, "transactions_2026-10-22T0000.csv")
        # The date is UTC's: 01:30 in Singapore on the 23rd is still the 22nd.
        early = datetime(2026, 10, 23, 1, 30, tzinfo=seed_demo.SGT)
        self.assertEqual(seed_demo.history_name("x", early), "demo-history_x_2026-10-22.csv")


class HistorySelectionTest(unittest.TestCase):
    def test_only_clients_without_demo_history_get_lines(self):
        clients, _, transactions = seed_demo.agent_dataset(AGENTS[0], 0, NOW)
        waiting = {clients[0]["client_id"], clients[5]["client_id"]}
        connection = MagicMock()
        connection.execute.return_value.fetchall.return_value = [(client,) for client in waiting]
        files = seed_demo.history_files(connection, [AGENTS[0]], "sg", NOW)
        self.assertEqual(len(files), 1)
        lines = parse(files[0]["body"])[1:-1]
        self.assertEqual({line.split(",")[1] for line in lines}, {str(client) for client in waiting})
        self.assertEqual(files[0]["clients"], 2)
        self.assertEqual(files[0]["name"], f"demo-history_{seed_demo.agent_suffix(AGENTS[0])}_2026-10-22.csv")
        query, parameters = connection.execute.call_args.args
        self.assertIn("NOT EXISTS", query)
        self.assertIn("bank_transaction_id LIKE %s", query)
        self.assertEqual(parameters[2], "DEMO-%")

    def test_no_file_when_every_client_has_its_history(self):
        connection = MagicMock()
        connection.execute.return_value.fetchall.return_value = []
        self.assertEqual(seed_demo.history_files(connection, AGENTS[:2], "sg", NOW), [])


class UploadTest(unittest.TestCase):
    item = dict(agent="agent-1", suffix="0a1b2c3d", name="demo-history_0a1b2c3d_2026-10-22.csv", body=b"x", records=1, clients=1)

    @staticmethod
    def s3(inbound=(), processing=()):
        s3 = MagicMock()
        s3.list_objects_v2.return_value = {"Contents": [{"Key": key} for key in inbound]}
        s3.get_paginator.return_value.paginate.return_value = [{"Contents": [{"Key": key} for key in processing]}]
        return s3

    def test_upload_is_create_only_with_a_checksum(self):
        s3 = self.s3()
        self.assertEqual(seed_demo.upload_history(s3, "bucket", [self.item], log=lambda message: None), 1)
        s3.put_object.assert_called_once_with(Bucket="bucket", Key="inbound/demo-history_0a1b2c3d_2026-10-22.csv", Body=b"x",
                                              ContentType="text/csv", ChecksumAlgorithm="SHA256", IfNoneMatch="*")
        s3.list_objects_v2.assert_called_once_with(Bucket="bucket", Prefix="inbound/demo-history_0a1b2c3d_", MaxKeys=1)
        s3.get_paginator.return_value.paginate.assert_called_once_with(Bucket="bucket", Prefix="processing/")

    def test_a_file_still_waiting_or_being_imported_means_nothing_is_sent(self):
        for s3 in (self.s3(inbound=["inbound/demo-history_0a1b2c3d_2026-10-21.csv"]),
                   self.s3(processing=["processing/run-1/demo-history_0a1b2c3d_2026-10-21.csv"])):
            self.assertEqual(seed_demo.upload_history(s3, "bucket", [self.item], log=lambda message: None), 0)
            s3.put_object.assert_not_called()

    def test_another_agents_or_the_banks_files_do_not_block(self):
        s3 = self.s3(processing=["processing/run-1/demo-history_ffffffff_2026-10-21.csv", "processing/run-2/transactions_2026-10-22T0000.csv"])
        self.assertEqual(seed_demo.upload_history(s3, "bucket", [self.item], log=lambda message: None), 1)

    def test_an_existing_object_is_left_alone(self):
        s3 = self.s3()
        error = Exception("exists")
        error.response = {"Error": {"Code": "PreconditionFailed"}}
        s3.put_object.side_effect = error
        self.assertEqual(seed_demo.upload_history(s3, "bucket", [self.item], log=lambda message: None), 0)

    def test_other_failures_are_raised(self):
        s3 = self.s3()
        s3.put_object.side_effect = RuntimeError("denied")
        with self.assertRaises(RuntimeError):
            seed_demo.upload_history(s3, "bucket", [self.item], log=lambda message: None)


class MainTest(unittest.TestCase):
    environment = {"BANK_FILES_BUCKET": "bank-files", "CLIENT_CRYPTO_KEY": VECTORS["encryptionKey"],
                   "NRIC_INDEX_KEY": VECTORS["indexKey"], "CRYPTO_KEY_ID": "dev-v1", "IMPORTER_DB_SECRET_ID": "arn:importer",
                   "AWS_REGION": "ap-southeast-1"}

    def test_without_a_bucket_the_seed_stops_before_touching_anything(self):
        with patch.dict(os.environ, {k: v for k, v in self.environment.items() if k != "BANK_FILES_BUCKET"}, clear=True), \
                patch.object(seed_demo, "agents") as agents, redirect_stderr(io.StringIO()) as error:
            self.assertEqual(seed_demo.main(), 2)
        agents.assert_not_called()
        self.assertIn("BANK_FILES_BUCKET", error.getvalue())
        self.assertFalse(hasattr(seed_demo, "TRANSACTION_COLUMNS"))

    def test_without_the_keys_the_seed_stops(self):
        with patch.dict(os.environ, dict(self.environment, NRIC_INDEX_KEY=""), clear=True), \
                patch.object(seed_demo, "agents") as agents, redirect_stderr(io.StringIO()):
            self.assertEqual(seed_demo.main(), 2)
        agents.assert_not_called()

    def test_order_clients_then_login_then_history_then_roster_then_cases(self):
        events, keys = [], []
        boto3 = MagicMock()
        sys.modules["boto3"] = boto3
        self.addCleanup(sys.modules.pop, "boto3", None)
        with patch.dict(os.environ, self.environment, clear=True), \
                patch.object(seed_demo, "agents", return_value=[(AGENTS[0], "sub")]), \
                patch.object(seed_demo, "connect", return_value=MagicMock()), \
                patch.object(seed_demo, "seed", side_effect=lambda *a: keys.append(a[4]) or events.append("clients") or (1, 1, 1)), \
                patch.object(seed_demo, "ensure_importer_login", side_effect=lambda *a: events.append("login")), \
                patch.object(seed_demo, "history_files", side_effect=lambda *a: events.append("render") or [UploadTest.item]), \
                patch.object(seed_demo, "upload_history", side_effect=lambda *a: events.append("upload") or 1), \
                patch.object(seed_demo, "roster", side_effect=lambda *a: events.append("roster") or {"accounts": []}), \
                patch.object(seed_demo, "seed_cases", side_effect=lambda *a: events.append("cases") or 0), \
                redirect_stdout(io.StringIO()):
            self.assertEqual(seed_demo.main(), 0)
        self.assertEqual(events, ["clients", "login", "render", "upload", "roster", "cases"])
        self.assertEqual(keys[0].key_id, "dev-v1")


if __name__ == "__main__":
    unittest.main()

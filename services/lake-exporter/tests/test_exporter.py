import tempfile
import unittest
import uuid
from datetime import date, datetime, timezone
from decimal import Decimal

import pyarrow as pa

import json

from lake_exporter import lake, setup
from lake_exporter.export import transform
from lake_exporter.pseudonym import Pseudonymizer, age_band, postal_sector, withhold_small_groups
from lake_exporter.tables import TABLES, grants_sql
from lake_exporter.verify import normalise

KEY = "k" * 40
NOW = datetime(2026, 10, 22, 4, 0, tzinfo=timezone.utc)
CLIENT = uuid.UUID("11111111-1111-4111-8111-111111111111")
AGENT = uuid.UUID("3f2b8c1e-7a44-4c1d-9e0f-1a2b3c4d5e6f")
SUB = "cognito-subject-1"

# Columns that hold a person's identity or free text, which no lake table may read.
PERSONAL = {"first_name", "last_name", "email_normalized", "phone_canonical", "address", "client_name", "client_email",
            "details", "subject", "body_text", "from_address", "to_address", "note", "fields_json", "excerpt", "filename",
            "bank_transaction_id", "email", "refresh_token_enc"}


def raw_rows():
    """One source row per table, shaped as psycopg returns them."""
    at = NOW
    case_id = uuid.uuid4()
    return {
        "agents": [{"id": AGENT, "cognito_sub": SUB, "role": "AGENT", "status": "ACTIVE", "created_at": at, "deleted_at": None}],
        "clients": [{"client_id": CLIENT, "legal_entity_id": "sg", "owning_agent_id": str(AGENT), "gender": "FEMALE",
                     "date_of_birth": date(1990, 5, 1), "postal_code": "560216", "lifecycle": "ACTIVE",
                     "verification_status": "APPROVED", "created_at": at, "updated_at": at, "verified_at": at, "deleted_at": None}],
        "accounts": [{"account_id": uuid.uuid4(), "client_id": CLIENT, "account_type": "Savings", "account_status": "Active",
                      "opening_date": date(2026, 1, 2), "initial_deposit": Decimal("500.0000"), "currency": "SGD",
                      "branch_id": "SG-CBD-01", "created_at": at, "deleted_at": None}],
        "transactions": [{"transaction_id": uuid.uuid4(), "client_id": CLIENT, "account_id": uuid.uuid4(), "source_system": "DEMO",
                          "type": "WITHDRAWAL", "amount": Decimal("89.9000"), "currency": "SGD", "occurred_at": at,
                          "status": "COMPLETED", "source_updated_at": None, "imported_at": at}],
        "cases": [{"id": case_id, "case_number": "CASE-2026-1001", "category": "TRANSACTION_DISPUTE", "status": "NEW",
                   "source": "GMAIL", "client_ref": str(CLIENT), "assigned_agent_id": SUB, "classified_by": "KEYWORD_RULES",
                   "classification_confidence": Decimal("0.80"), "category_needs_review": False, "received_at": at,
                   "created_at": at, "updated_at": at}],
        "case_events": [{"id": uuid.uuid4(), "case_id": case_id, "event_type": "CREATED", "actor_id": SUB, "from_status": None,
                         "to_status": "NEW", "occurred_at": at}],
        "case_messages": [{"id": uuid.uuid4(), "case_id": case_id, "direction": "INBOUND", "sent_by": None, "occurred_at": at}],
        "case_requirements": [{"case_id": case_id, "code": "STATEMENT", "position": 1, "status": "PENDING", "attachment_id": None,
                               "updated_by": None, "updated_at": None}],
        "document_readings": [{"attachment_id": uuid.uuid4(), "case_id": case_id, "mime_type": "application/pdf", "size_bytes": 1024,
                               "status": "READ", "document_type": "STATEMENT", "suggested_requirement": "STATEMENT", "read_at": at}],
    }


class Tokens(unittest.TestCase):

    def test_a_token_is_stable_keyed_and_kept_apart_by_kind(self):
        tokens = Pseudonymizer(KEY)
        self.assertEqual(tokens.token("client", CLIENT), tokens.token("client", str(CLIENT).upper()))
        self.assertRegex(tokens.token("client", CLIENT), r"^client_[0-9a-f]{16}$")
        self.assertNotEqual(tokens.token("client", CLIENT), tokens.token("account", CLIENT))
        self.assertNotEqual(tokens.token("client", CLIENT), Pseudonymizer("z" * 40).token("client", CLIENT))

    def test_a_short_key_is_refused(self):
        with self.assertRaises(ValueError):
            Pseudonymizer("short")

    def test_a_typed_in_client_reference_is_not_a_client(self):
        tokens = Pseudonymizer(KEY)
        self.assertEqual(tokens.client_ref(f" {CLIENT} "), tokens.token("client", CLIENT))
        self.assertIsNone(tokens.client_ref("Walk-in Tan Ah Kow"))

    def test_details_shared_by_fewer_than_five_clients_are_withheld(self):
        common = [{"postal_sector": "56", "age_band": "30-39", "gender": "FEMALE"} for _ in range(5)]
        rare = [{"postal_sector": "27", "age_band": "70+", "gender": "MALE"},
                {"postal_sector": "52", "age_band": "40-49", "gender": "FEMALE"}]
        rows = common + rare
        withheld = withhold_small_groups(rows, 5)
        self.assertTrue(all(row == {"postal_sector": "56", "age_band": "30-39", "gender": "FEMALE"} for row in rows[:5]))
        self.assertEqual([tuple(row.values()) for row in rows[5:]], [(None, None, None), (None, None, None)])
        self.assertEqual(withheld, 6)
        groups = {}
        for row in rows:
            key = tuple(row.values())
            if any(key):
                groups[key] = groups.get(key, 0) + 1
        self.assertGreaterEqual(min(groups.values()), 5)

    def test_a_coarser_group_is_kept_when_it_is_big_enough(self):
        rows = [{"postal_sector": str(10 + n), "age_band": "30-39", "gender": "FEMALE"} for n in range(5)]
        withhold_small_groups(rows, 5)
        self.assertEqual({(row["age_band"], row["gender"]) for row in rows}, {("30-39", "FEMALE")})
        self.assertTrue(all(row["postal_sector"] is None for row in rows))

    def test_coarse_values_replace_birth_dates_and_addresses(self):
        today = date(2026, 10, 22)
        self.assertEqual(age_band(date(1990, 10, 23), today), "30-39")
        self.assertEqual(age_band(date(1996, 10, 22), today), "30-39")
        self.assertEqual(age_band(date(2010, 1, 1), today), "under 20")
        self.assertEqual(age_band(date(1940, 1, 1), today), "70+")
        self.assertEqual(postal_sector("560216"), "56")
        self.assertIsNone(postal_sector(None))


class Tables(unittest.TestCase):

    def test_no_table_reads_a_personal_or_free_text_column(self):
        for table in TABLES:
            for source, columns in table.reads.items():
                self.assertFalse(PERSONAL & set(columns), f"{table.name} reads {PERSONAL & set(columns)} from {source}")
                for column in columns:
                    self.assertIn(column, table.sql, f"{table.name} grants {column} but does not select it")

    def test_every_row_matches_its_table_schema_and_agents_share_one_token_across_services(self):
        rows = transform(raw_rows(), KEY, NOW.date(), min_group=1)
        for table in TABLES:
            self.assertEqual(list(rows[table.name][0]), table.schema.names, table.name)
            pa.Table.from_pylist(rows[table.name], schema=table.schema)
        self.assertEqual(rows["clients"][0]["owning_agent"], rows["agents"][0]["agent"])
        self.assertEqual(rows["cases"][0]["agent"], rows["agents"][0]["agent"])
        self.assertEqual(rows["cases"][0]["client"], rows["clients"][0]["client"])
        self.assertEqual(rows["transactions"][0]["client"], rows["clients"][0]["client"])
        self.assertTrue(rows["cases"][0]["client_linked"])
        self.assertEqual(rows["clients"][0]["age_band"], "30-39")

    def test_the_reader_is_granted_columns_not_whole_tables(self):
        grants = grants_sql()
        self.assertEqual(set(grants), {"user_management", "client_management", "client_request_case_management"})
        client_grant = next(line for line in grants["client_management"] if "client_management.client " in line)
        self.assertIn("GRANT SELECT (client_id,", client_grant)
        self.assertNotIn("first_name", client_grant)


class Lake(unittest.TestCase):

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.catalog = lake.open_catalog({"LAKE_DIR": self.dir.name})
        self.table = next(t for t in TABLES if t.name == "transactions")
        self.rows = transform(raw_rows(), KEY, NOW.date())["transactions"]

    def tearDown(self):
        self.dir.cleanup()

    def test_unchanged_content_adds_no_snapshot_and_a_change_keeps_the_old_one(self):
        first = lake.write(self.catalog, "transactions", self.table.schema, self.rows)
        again = lake.write(self.catalog, "transactions", self.table.schema, self.rows)
        self.assertTrue(first.changed)
        self.assertFalse(again.changed)
        self.assertEqual(len(lake.snapshots(self.catalog, "transactions")), 1)

        settled = [dict(self.rows[0], status="FAILED")]
        self.assertTrue(lake.write(self.catalog, "transactions", self.table.schema, settled).changed)
        history = lake.snapshots(self.catalog, "transactions")
        now = lake.query_engine(self.catalog).execute("SELECT status, amount FROM transactions").fetchall()
        before = lake.query_engine(self.catalog, {"transactions": history[0].snapshot_id}).execute(
            "SELECT status FROM transactions").fetchall()
        self.assertEqual(now, [("FAILED", Decimal("89.9000"))])
        self.assertEqual(before, [("COMPLETED",)])

    def test_each_run_is_recorded(self):
        written = [lake.write(self.catalog, "transactions", self.table.schema, self.rows)]
        lake.record_run(self.catalog, written, NOW)
        lake.record_run(self.catalog, [lake.write(self.catalog, "transactions", self.table.schema, self.rows)], NOW)
        runs = lake.query_engine(self.catalog).execute("SELECT table_name, rows, changed FROM export_runs ORDER BY changed DESC").fetchall()
        self.assertEqual(runs, [("transactions", 1, True), ("transactions", 1, False)])


class OnAws(unittest.TestCase):

    def test_an_s3_tables_bucket_is_reached_through_its_iceberg_endpoint_with_signed_requests(self):
        properties = lake.catalog_properties(
            {"LAKE_TABLE_BUCKET_ARN": "arn:aws:s3tables:ap-southeast-1:123456789012:bucket/scrooge-crm-dev-lake"})
        self.assertEqual(properties["uri"], "https://s3tables.ap-southeast-1.amazonaws.com/iceberg")
        self.assertEqual(properties["warehouse"], "arn:aws:s3tables:ap-southeast-1:123456789012:bucket/scrooge-crm-dev-lake")
        self.assertEqual((properties["rest.sigv4-enabled"], properties["rest.signing-name"], properties["rest.signing-region"]),
                         ("true", "s3tables", "ap-southeast-1"))
        self.assertNotIn("token", properties)


class FakeSecrets:
    def __init__(self, values=None):
        self.values = dict(values or {})
        self.puts = []

    def describe_secret(self, SecretId):
        return {"VersionIdsToStages": {"v1": ["AWSCURRENT"]}} if SecretId in self.values else {}

    def get_secret_value(self, SecretId):
        return {"SecretString": self.values[SecretId]}

    def put_secret_value(self, SecretId, SecretString):
        self.values[SecretId] = SecretString
        self.puts.append(SecretId)


class Setup(unittest.TestCase):

    def test_the_first_run_makes_the_key_and_password_and_later_runs_keep_them(self):
        client = FakeSecrets()
        first = setup.ensure_secrets(client, "reader", "key")
        key = json.loads(client.values["key"])["key"]
        second = setup.ensure_secrets(client, "reader", "key")
        self.assertEqual(first, second)
        self.assertGreaterEqual(len(key), 32)
        self.assertEqual(client.puts, ["key", "reader"])
        self.assertEqual(json.loads(client.values["reader"])["username"], "crm_lake_reader")


class Comparing(unittest.TestCase):

    def test_postgres_and_duckdb_answers_compare_equal(self):
        self.assertEqual(normalise([("COMPLETED", 3, Decimal("10.5000"))]), normalise([("COMPLETED", 3, 10.5)]))
        self.assertEqual(normalise([("b", None), ("a", 1)]), [("a", 1), ("b", None)])


if __name__ == "__main__":
    unittest.main()

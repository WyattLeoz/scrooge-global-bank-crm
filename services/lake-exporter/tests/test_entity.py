import tempfile
import unittest
import uuid
from datetime import timedelta

from lake_exporter import lake, server
from lake_exporter.export import transform
from lake_exporter.tables import TABLES
from test_exporter import KEY, NOW, raw_rows
from test_server import scripted

OTHER_CLIENT = uuid.UUID("22222222-2222-4222-8222-222222222222")


def two_entities():
    """raw_rows()'s client in "sg", plus one client of "my" with an account, a transaction and a case with its history,
    and a case with no client."""
    raw = raw_rows()
    theirs = dict(raw["clients"][0], client_id=OTHER_CLIENT, legal_entity_id="my")
    raw["clients"].append(theirs)
    account = uuid.uuid4()
    raw["accounts"].append(dict(raw["accounts"][0], account_id=account, client_id=OTHER_CLIENT))
    raw["transactions"].append(dict(raw["transactions"][0], transaction_id=uuid.uuid4(), account_id=account, client_id=OTHER_CLIENT))
    raw["outreach_attempts"].append(dict(raw["outreach_attempts"][0], attempt_id=uuid.uuid4(), client_id=OTHER_CLIENT,
                                         legal_entity_id="my"))
    for client, number in ((OTHER_CLIENT, "CASE-2026-2001"), (None, "CASE-2026-3001")):
        case = uuid.uuid4()
        raw["cases"].append(dict(raw["cases"][0], id=case, case_number=number, client_ref=str(client) if client else "walk-in"))
        raw["case_events"].append(dict(raw["case_events"][0], id=uuid.uuid4(), case_id=case))
        raw["case_messages"].append(dict(raw["case_messages"][0], id=uuid.uuid4(), case_id=case))
    return raw


class AnAdminSeesOnlyTheirLegalEntity(unittest.TestCase):

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        catalog = lake.open_catalog({"LAKE_DIR": self.dir.name})
        rows = transform(two_entities(), KEY, NOW.date(), min_group=1)
        for table in TABLES:
            lake.write(catalog, table.name, table.schema, rows[table.name])
        lake.record_run(catalog, [lake.Written("cases", 3, True)], NOW)
        self.converse, _ = scripted()

    def tearDown(self):
        self.dir.cleanup()

    def app(self, entity):
        return server.App({"LAKE_DIR": self.dir.name, "LAKE_AGENT_AUTH": "local", "LAKE_LEGAL_ENTITY_ID": entity,
                           "LAKE_STATE_DIR": tempfile.mkdtemp()}, self.converse)

    def rows(self, app, sql):
        return app.lake.engine().execute(sql).fetchall()

    def test_an_admin_of_one_entity_gets_no_rows_of_another(self):
        app = self.app("sg")
        self.assertEqual(self.rows(app, "SELECT DISTINCT legal_entity_id FROM clients"), [("sg",)])
        self.assertEqual(self.rows(app, "SELECT count(*) FROM clients WHERE legal_entity_id = 'my'"), [(0,)])
        for table in ("accounts", "transactions", "outreach_attempts"):
            self.assertEqual(self.rows(app, f"SELECT count(*) FROM {table}"), [(1,)], table)
            self.assertEqual(self.rows(app, f"SELECT count(*) FROM {table} t LEFT JOIN clients c USING (client) "
                                            f"WHERE c.client IS NULL"), [(0,)], table)
        # Its own case and the case with no client, which belongs to the deployment.
        self.assertEqual(self.rows(app, "SELECT case_number FROM cases ORDER BY 1"), [("CASE-2026-1001",), ("CASE-2026-3001",)])
        for table in ("case_events", "case_messages"):
            self.assertEqual(self.rows(app, f'SELECT count(*) FROM {table} WHERE "case" NOT IN (SELECT "case" FROM cases)'), [(0,)])
            self.assertEqual(self.rows(app, f"SELECT count(*) FROM {table}"), [(2,)])

    def test_the_other_entity_sees_its_own_and_not_the_first(self):
        app = self.app("my")
        self.assertEqual(self.rows(app, "SELECT DISTINCT legal_entity_id FROM clients"), [("my",)])
        self.assertEqual(self.rows(app, "SELECT case_number FROM cases ORDER BY 1"), [("CASE-2026-2001",), ("CASE-2026-3001",)])
        self.assertEqual(self.rows(app, "SELECT count(*) FROM transactions"), [(1,)])

    def test_a_cached_answer_is_never_served_to_another_entity(self):
        ours, theirs = self.app("sg"), self.app("my")
        theirs.state = ours.state  # one shared store, as the DynamoDB table is on AWS
        self.assertFalse(ours.ask("How many cases are there?", [])["cached"])
        self.assertTrue(ours.ask("How many cases are there?", [])["cached"])
        self.assertFalse(theirs.ask("How many cases are there?", [])["cached"])

    def test_the_profile_the_model_is_given_is_the_entitys_own(self):
        profile = self.app("sg").lake.profile
        self.assertEqual(profile.split("legal_entity_id is one of ")[1].split(";")[0].split("\n")[0], "sg")


if __name__ == "__main__":
    unittest.main()

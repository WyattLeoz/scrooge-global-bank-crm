import contextlib
import io
import json
import re
import tempfile
import time
import unittest
import uuid
from datetime import timedelta

from lake_exporter import audit, export, lake, server, state
from lake_exporter.export import transform
from lake_exporter.tables import TABLES
from test_exporter import KEY, NOW, raw_rows
from test_server import scripted

# The audit-ingestion Lambda's own rules for details (lambdas/audit-ingestion/audit_ingestion/handler.py).
DETAIL_KEY = re.compile(r"^[a-z][A-Za-z0-9]{0,31}$")
DETAIL_TEXT = re.compile(r"^[A-Za-z0-9_.:+,-]{1,200}$")
QUESTION = "How many cases are there?"


class Bus:
    """EventBridge's PutEvents: takes events, or fails the whole call or some entries when told to."""

    def __init__(self):
        self.events, self.down, self.reject = [], False, False

    def __call__(self, Entries):
        if self.down:
            raise ConnectionError("EventBridge unreachable")
        if self.reject:
            return {"FailedEntryCount": len(Entries), "Entries": [{"ErrorCode": "InternalFailure"} for _ in Entries]}
        self.events += [dict(entry, Detail=json.loads(entry["Detail"])) for entry in Entries]
        return {"FailedEntryCount": 0, "Entries": [{"EventId": str(uuid.uuid4())} for _ in Entries]}

    def details(self, action=None):
        return [e["Detail"] for e in self.events if action is None or e["Detail"]["action"] == action]


def follows_the_contract(test, detail):
    test.assertEqual(detail["schemaVersion"], 1)
    test.assertEqual(str(uuid.UUID(detail["eventId"])), detail["eventId"])
    test.assertRegex(detail["action"], r"^LAKE_[A-Z_]+$")
    test.assertIn(detail["outcome"], {"SUCCEEDED", "FAILED"})
    test.assertRegex(detail["occurredAt"], r"^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{3}Z$")
    test.assertLessEqual(len(detail.get("details", {})), 12)
    for key, value in detail.get("details", {}).items():
        test.assertRegex(key, DETAIL_KEY)
        test.assertTrue(isinstance(value, (bool, int)) or DETAIL_TEXT.fullmatch(value), f"{key}={value!r}")
    test.assertTrue(set(detail) <= {"schemaVersion", "eventId", "idempotencyKey", "legalEntityId", "correlationId", "actorId",
                                     "action", "outcome", "reasonCode", "occurredAt", "details"})


class Publishing(unittest.TestCase):

    def setUp(self):
        self.bus = Bus()
        self.store = state.Memory(tempfile.mkdtemp())
        self.audit = audit.Audit({"LAKE_AUDIT_EVENT_BUS": "crm-events", "LAKE_LEGAL_ENTITY_ID": "sg"}, self.store, self.bus)

    def test_an_event_goes_to_the_crm_bus_as_the_lake(self):
        self.audit.record("LAKE_TEST_SAVED", "admin-1", "answer-1", details={"answerId": "answer-1",
                                                                             "dataVersion": "2026-10-22 04:00:00+00:00"})
        [event] = self.bus.events
        self.assertEqual((event["Source"], event["DetailType"], event["EventBusName"]), ("crm.lake-exporter", "CRM Audit Event", "crm-events"))
        follows_the_contract(self, event["Detail"])
        self.assertEqual(event["Detail"]["legalEntityId"], "sg")
        self.assertEqual(event["Detail"]["details"]["dataVersion"], "2026-10-22T04:00:00+00:00")
        self.assertEqual(self.store.items("audit"), {})

    def test_an_event_eventbridge_did_not_take_is_kept_and_sent_again_with_the_same_id(self):
        self.bus.down = True
        with contextlib.redirect_stdout(io.StringIO()) as log:
            sent = self.audit.record("LAKE_TEST_SAVED", "admin-1", "answer-1")
        self.assertIn(sent["eventId"], log.getvalue())
        self.assertEqual(list(self.store.items("audit")), [sent["eventId"]])
        self.bus.down = False
        self.assertEqual(self.audit.resend(), 0)  # left to its own request for a minute
        self.assertEqual(self.audit.resend(now=time.time() + 61), 1)
        self.assertEqual([d["eventId"] for d in self.bus.details()], [sent["eventId"]])
        self.assertEqual(self.store.items("audit"), {})

    def test_a_rejected_entry_is_kept_too(self):
        self.bus.reject = True
        with contextlib.redirect_stdout(io.StringIO()):
            self.audit.record("LAKE_TEST_SAVED", "admin-1", "answer-1")
        self.assertEqual(len(self.store.items("audit")), 1)

    def test_without_a_bus_events_are_only_logged(self):
        local = audit.Audit({}, self.store)
        with contextlib.redirect_stdout(io.StringIO()) as log:
            local.record("LAKE_TEST_SAVED", "admin-1", "answer-1")
        self.assertEqual(json.loads(log.getvalue())["action"], "LAKE_TEST_SAVED")
        self.assertEqual(self.store.items("audit"), {})

    def test_values_are_made_codes_the_contract_accepts(self):
        self.assertEqual(audit.code("2026-10-22 04:00:00.123+00:00"), "2026-10-22T04:00:00.123+00:00")
        self.assertEqual(audit.code("a b/c"), "a_b_c")
        self.assertEqual(audit.reason(server.BadRequest()), "BAD_REQUEST")


class LakeActionsAreAudited(unittest.TestCase):

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        catalog = lake.open_catalog({"LAKE_DIR": self.dir.name})
        rows = transform(raw_rows(), KEY, NOW.date())
        for table in TABLES:
            lake.write(catalog, table.name, table.schema, rows[table.name])
        lake.record_run(catalog, [lake.Written("cases", 1, True)], NOW)
        self.converse, _ = scripted()
        self.app = server.App({"LAKE_DIR": self.dir.name, "LAKE_AGENT_AUTH": "local", "LAKE_AGENT_MODEL": "test-model"}, self.converse)
        self.bus = Bus()
        self.app.audit = audit.Audit({"LAKE_AUDIT_EVENT_BUS": "crm-events"}, self.app.state, self.bus)
        self.admin = ("3f2b8c1e-7a44-4c1d-9e0f-1a2b3c4d5e6f", "ADMIN")

    def tearDown(self):
        self.dir.cleanup()

    def everything_sent(self):
        return json.dumps(self.bus.events)

    def test_a_question_records_who_was_given_which_answer_from_which_tables_but_never_the_question(self):
        answer = self.app.ask(QUESTION, [], asker=self.admin)
        again = self.app.ask(QUESTION, [], asker=self.admin)
        first, second = self.bus.details("LAKE_QUESTION_ASKED")
        for detail in (first, second):
            follows_the_contract(self, detail)
            self.assertEqual(detail["actorId"], self.admin[0])
        self.assertEqual((first["correlationId"], first["reasonCode"]), (answer["id"], "ANSWERED"))
        self.assertEqual((second["correlationId"], second["reasonCode"]), (again["id"], "FROM_CACHE"))
        self.assertEqual({k: first["details"][k] for k in ("answerId", "tables", "queries", "rows", "cached", "followUp")},
                         {"answerId": answer["id"], "tables": "cases", "queries": 1, "rows": 1, "cached": False, "followUp": False})
        self.assertEqual(first["details"]["dataVersion"], audit.code(answer["dataAsOf"]))
        self.assertNotIn("cases are there", self.everything_sent().lower())
        self.assertNotIn("SELECT", self.everything_sent())

    def test_a_question_that_could_not_be_answered_is_recorded_as_failed(self):
        with self.assertRaises(server.BadRequest):
            self.app.start("   ", [], asker=self.admin)
        [failed] = self.bus.details("LAKE_QUESTION_ASKED")
        follows_the_contract(self, failed)
        self.assertEqual((failed["outcome"], failed["reasonCode"]), ("FAILED", "BAD_REQUEST"))

    def test_nobody_asking_records_nothing(self):
        self.app.ask(QUESTION, [])
        self.assertEqual(self.bus.events, [])

    def test_feedback_a_saved_test_and_triage_are_recorded_without_the_note(self):
        answer = self.app.ask(QUESTION, [], asker=self.admin)
        self.app.feedback(answer["id"], False, "the client Tan Ah Kow said otherwise", self.admin[0])
        self.app.save_test(answer["id"], self.admin[0])
        self.app.state.put("review", answer["id"], {"passed": False, "kind": "answer", "reason": "r", "at": "t",
                                                     "criteria": [{"name": "concise", "met": False}]})
        self.app.triage(("root-1", "ROOT_ADMIN"), answer["id"], "answer", "", ["concise"])
        [feedback] = self.bus.details("LAKE_ANSWER_FEEDBACK")
        [saved] = self.bus.details("LAKE_TEST_SAVED")
        [triaged] = self.bus.details("LAKE_TRIAGED")
        for detail in (feedback, saved, triaged):
            follows_the_contract(self, detail)
            self.assertEqual(detail["correlationId"], answer["id"])
        self.assertEqual((feedback["reasonCode"], feedback["details"]["withNote"]), ("UNHELPFUL", True))
        self.assertEqual((triaged["actorId"], triaged["reasonCode"], triaged["details"]["overruled"]), ("root-1", "ANSWER_CASE", 1))
        self.assertNotIn("Tan Ah Kow", self.everything_sent())


class ExportRunsAreAudited(unittest.TestCase):

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.env = {"LAKE_DIR": self.dir.name, "LAKE_TOKEN_KEY": KEY}
        self.bus = Bus()
        self.audit = audit.Audit({"LAKE_AUDIT_EVENT_BUS": "crm-events"}, None, self.bus)

    def tearDown(self):
        self.dir.cleanup()

    def test_a_run_is_recorded_by_the_system_with_its_counts(self):
        source = raw_rows()
        export.audited_run(self.env, self.audit, NOW, read=lambda env, since: (source, {name: NOW for name in source}))
        [run] = self.bus.details("LAKE_EXPORT_RUN")
        follows_the_contract(self, run)
        self.assertEqual((run["actorId"], run["outcome"], run["correlationId"]), ("SYSTEM", "SUCCEEDED", "lake-export-20261022T040000Z"))
        self.assertEqual(run["details"]["tables"], len(TABLES))
        self.assertEqual(run["details"]["fullReads"], len(TABLES))

    def test_a_failed_run_is_recorded_and_still_fails(self):
        def broken(env, since):
            raise TimeoutError("database did not answer")

        with self.assertRaises(TimeoutError):
            export.audited_run(self.env, self.audit, NOW + timedelta(minutes=15), read=broken)
        [run] = self.bus.details("LAKE_EXPORT_RUN")
        self.assertEqual((run["outcome"], run["reasonCode"]), ("FAILED", "TIMEOUT_ERROR"))
        self.assertNotIn("database did not answer", json.dumps(self.bus.events))


if __name__ == "__main__":
    unittest.main()

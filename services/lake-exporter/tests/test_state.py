import tempfile
import threading
import time
import unittest

import botocore.session
from botocore.validate import ParamValidator

from lake_exporter import lake, server, state
from lake_exporter.export import transform
from lake_exporter.tables import TABLES
from test_exporter import KEY, NOW, raw_rows
from test_server import scripted

DYNAMODB = botocore.session.get_session().get_service_model("dynamodb")


class FakeDynamoDB:
    """The calls state.Dynamo makes, checked against DynamoDB's own request model, over a dict. Queries
    come back two items a page, so paging is exercised."""

    def __init__(self):
        self.items = {}

    def _check(self, operation, params):
        report = ParamValidator().validate(params, DYNAMODB.operation_model(operation).input_shape)
        if report.has_errors():
            raise AssertionError(report.generate_report())

    @staticmethod
    def _id(key):
        return key["pk"]["S"], key["sk"]["S"]

    def put_item(self, **params):
        self._check("PutItem", params)
        self.items[self._id(params["Item"])] = dict(params["Item"])

    def get_item(self, **params):
        self._check("GetItem", params)
        item = self.items.get(self._id(params["Key"]))
        return {"Item": dict(item)} if item else {}

    def delete_item(self, **params):
        self._check("DeleteItem", params)
        self.items.pop(self._id(params["Key"]), None)

    def query(self, **params):
        self._check("Query", params)
        assert params["KeyConditionExpression"] == "pk = :kind"
        kind = params["ExpressionAttributeValues"][":kind"]["S"]
        keys = sorted(k for k in self.items if k[0] == kind)
        if "ExclusiveStartKey" in params:
            keys = [k for k in keys if k > self._id(params["ExclusiveStartKey"])]
        page = {"Items": [dict(self.items[k]) for k in keys[:2]]}
        if len(keys) > 2:
            page["LastEvaluatedKey"] = {"pk": {"S": keys[1][0]}, "sk": {"S": keys[1][1]}}
        return page

    def update_item(self, **params):
        self._check("UpdateItem", params)
        names, values = params["ExpressionAttributeNames"], params["ExpressionAttributeValues"]
        assert params["UpdateExpression"] == "ADD #n :one SET #value = :value"
        item = self.items.setdefault(self._id(params["Key"]), dict(params["Key"]))
        item[names["#n"]] = {"N": str(int(item.get(names["#n"], {"N": "0"})["N"]) + int(values[":one"]["N"]))}
        item[names["#value"]] = values[":value"]


class Stores(unittest.TestCase):

    def stores(self):
        return [state.Memory(tempfile.mkdtemp()), state.Dynamo("lake-agent", FakeDynamoDB())]

    def test_values_are_kept_listed_counted_and_dropped(self):
        for store in self.stores():
            with self.subTest(type(store).__name__):
                store.put("test", "a", {"question": "A?"})
                store.put("test", "b", {"question": "B?"})
                store.put("test", "c", {"question": "C?"})
                self.assertEqual(store.get("test", "b"), {"question": "B?"})
                self.assertEqual(sorted(store.items("test")), ["a", "b", "c"])
                store.drop("test", "b")
                self.assertIsNone(store.get("test", "b"))
                store.add("count", "q", {"question": "q"})
                store.add("count", "q", {"question": "Q?"})
                self.assertEqual(store.get("count", "q"), {"question": "Q?", "n": 2})

    def test_a_value_past_its_lifetime_is_gone_before_it_is_removed(self):
        for store in self.stores():
            with self.subTest(type(store).__name__):
                store.put("answer", "old", {"answer": "x"}, ttl=-1)
                store.put("answer", "new", {"answer": "y"}, ttl=60)
                self.assertIsNone(store.get("answer", "old"))
                self.assertEqual(list(store.items("answer")), ["new"])

    def test_locally_the_lasting_kinds_survive_a_restart_and_answers_do_not(self):
        folder = tempfile.mkdtemp()
        store = state.Memory(folder)
        store.add("count", "q", {"question": "Q?"})
        store.put("answer", "a", {"answer": "x"}, ttl=60)
        again = state.Memory(folder)
        self.assertEqual(again.get("count", "q"), {"question": "Q?", "n": 1})
        self.assertIsNone(again.get("answer", "a"))


class TwoCopies(unittest.TestCase):
    """Two copies of the agent behind the load balancer, sharing one table."""

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        catalog = lake.open_catalog({"LAKE_DIR": self.dir.name})
        rows = transform(raw_rows(), KEY, NOW.date())
        for table in TABLES:
            lake.write(catalog, table.name, table.schema, rows[table.name])
        lake.record_run(catalog, [lake.Written("cases", 1, True)], NOW)
        self.table = state.Dynamo("lake-agent", FakeDynamoDB())

    def tearDown(self):
        self.dir.cleanup()

    def copy(self, converse, **env):
        app = server.App({"LAKE_DIR": self.dir.name, "LAKE_AGENT_AUTH": "local", "LAKE_AGENT_MODEL": "test-model", **env}, converse)
        app.state = self.table
        return app

    def test_an_answer_counts_and_feedback_made_on_one_are_seen_by_the_other(self):
        converse, calls = scripted()
        first, second = self.copy(converse), self.copy(converse)
        answer = first.ask("How many cases are there?", [])
        self.assertTrue(second.ask("How many cases are there?", [])["cached"])
        self.assertEqual(len(calls), 2)  # answered once, by the first copy
        self.assertEqual(second.popular()[0], {"question": "How many cases are there?", "count": 2})
        second.save_test(answer["id"], "local-admin")
        self.assertEqual(first.suggest("how many cases are there")[0], "How many cases are there?")
        second.feedback(answer["id"], False, "wrong", "local-admin")
        self.assertFalse(first.ask("How many cases are there?", [])["cached"])

    def test_a_slow_answer_started_on_one_is_fetched_from_the_other(self):
        release = threading.Event()

        def slow(**request):
            release.wait(5)
            return {"output": {"message": {"role": "assistant", "content": [{"text": "Done."}]}}}

        first, second = self.copy(slow, LAKE_ASK_WAIT="0.1"), self.copy(slow)
        status, body = first.start("Slow question?", [])
        self.assertEqual(status, 202)
        self.assertEqual(second.job(body["jobId"])[0], 202)
        release.set()
        first.jobs.get_item(body["jobId"]).result(timeout=5)
        self.assertEqual(second.job(body["jobId"]), (200, first.job(body["jobId"])[1]))
        self.assertEqual(second.job(body["jobId"])[1]["answer"], "Done.")

    def test_a_failure_on_one_is_reported_by_the_other(self):
        converse, _ = scripted()
        first, second = self.copy(converse, LAKE_ASK_WAIT="5"), self.copy(converse)
        first.lake.tables = {}
        with self.assertRaises(server.Unavailable):
            first.start("How many cases are there?", [])
        job = next(iter(self.table.items("job")))
        with self.assertRaises(server.Unavailable) as raised:
            second.job(job)
        self.assertIn("no data yet", str(raised.exception))

    def test_a_question_left_running_by_an_earlier_release_with_no_deadline_expires(self):
        converse, _ = scripted()
        second = self.copy(converse)
        self.table.put("job", "orphan", {"status": "running", "steps": [], "at": time.time() - server.JOB_STALE - 1}, 60)
        with self.assertRaises(server.NotFound):
            second.job("orphan")

    def test_a_question_left_by_a_copy_that_stopped_is_reported_failed_once_past_its_deadline(self):
        converse, _ = scripted()
        second = self.copy(converse)
        sent = []
        second.audit.record = lambda *args, **kwargs: sent.append(args)
        left = {"status": "running", "owner": "gone:1:abcd", "asker": "local-admin", "steps": [{"kind": "query", "text": "Counting"}]}
        self.table.put("job", "orphan", {**left, "deadline": time.time() + 60, "at": time.time()}, 60)
        self.assertEqual(second.job("orphan")[0], 202)  # still within its deadline: the owner may yet answer
        self.table.put("job", "orphan", {**left, "deadline": time.time() - 1, "at": time.time() - 200}, 60)
        for _ in range(2):  # reported failed, and stays failed, whichever copy is asked
            with self.assertRaises(server.Unavailable) as raised:
                second.job("orphan")
            self.assertIn("stopped before it finished. Ask again.", str(raised.exception))
        self.assertEqual(self.table.get("job", "orphan")["status"], "failed")
        self.assertEqual([(action, actor, outcome, reason) for action, actor, _, outcome, reason, _ in sent],
                         [("LAKE_QUESTION_ASKED", "local-admin", "FAILED", "COPY_STOPPED")])

    def test_a_question_this_copy_is_still_answering_is_not_taken_for_a_stopped_one(self):
        release = threading.Event()

        def slow(**request):
            release.wait(5)
            return {"output": {"message": {"role": "assistant", "content": [{"text": "Done."}]}}}

        first = self.copy(slow, LAKE_ASK_WAIT="0.1")
        status, body = first.start("Slow question?", [], asker=("local-admin", "ADMIN"))
        self.assertEqual(status, 202)
        kept = self.table.get("job", body["jobId"])
        self.assertEqual((kept["owner"], kept["asker"]), (first.copy, "local-admin"))
        self.table.put("job", body["jobId"], {**kept, "deadline": time.time() - 1}, 60)
        self.assertEqual(first.job(body["jobId"])[0], 202)
        release.set()
        first.jobs.get_item(body["jobId"]).result(timeout=5)
        self.assertEqual(first.job(body["jobId"])[0], 200)


if __name__ == "__main__":
    unittest.main()

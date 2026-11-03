import contextlib
import io
import json
import tempfile
import time
import unittest

from lake_exporter import agent, ai_metrics, lake, online
from lake_exporter.export import transform
from lake_exporter.tables import TABLES
from test_exporter import KEY, NOW, raw_rows

QUESTION = "How many cases are there?"
QUERY = "SELECT count(*) AS cases FROM cases"
PROFILING = "SELECT client, gender AS g FROM clients UNION ALL SELECT 'client_0123456789abcdef', 'MALE'"


class ClientError(Exception):
    """Shaped like botocore's ClientError, which carries the AWS error code in response."""

    def __init__(self, code):
        super().__init__(code)
        self.response = {"Error": {"Code": code}}


class ReadTimeoutError(Exception):
    """Named like botocore's."""


def scripted(*replies, pause=0.0):
    """A converse giving `replies` in turn: a string is text, a dict a query, an exception is raised."""
    queue = list(replies)

    def converse(**request):
        time.sleep(pause)
        reply = queue.pop(0)
        if isinstance(reply, Exception):
            raise reply
        content = [{"text": reply}] if isinstance(reply, str) else [{"toolUse": {"toolUseId": "t", "name": "run_sql",
                                                                                 "input": reply}}]
        return {"output": {"message": {"role": "assistant", "content": content}},
                "usage": {"inputTokens": 1200, "outputTokens": 80}, "stopReason": "end_turn"}
    return converse


def lines_of(out):
    return [json.loads(line) for line in out.getvalue().splitlines() if line.startswith('{"_aws"')]


class AgentMetrics(unittest.TestCase):

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        catalog = lake.open_catalog({"LAKE_DIR": self.dir.name})
        rows = transform(raw_rows(), KEY, NOW.date())
        for table in TABLES:
            lake.write(catalog, table.name, table.schema, rows[table.name])
        self.duck = agent.engine(catalog)

    def tearDown(self):
        self.dir.cleanup()

    def ask(self, converse, **options):
        """(answer or the error ask raised, metric lines written, everything written)."""
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            try:
                result = agent.ask(QUESTION, self.duck, converse, "global.moonshotai.kimi-k3", profile="(test)", **options)
            except Exception as error:  # noqa: BLE001 - the test looks at it
                result = error
        return result, lines_of(out), out.getvalue()

    def test_one_answered_call_is_one_ok_line_in_embedded_metric_format(self):
        answer, lines, written = self.ask(scripted("No cases."))
        self.assertEqual(answer.text, "No cases.")
        self.assertEqual(written.count("\n"), 1)
        self.assertTrue(written.startswith('{"_aws":'), "the log event is the JSON object itself")
        line = lines[0]
        self.assertEqual(line["_aws"]["CloudWatchMetrics"], [
            {"Namespace": "CRM/AI", "Dimensions": [["feature", "outcome"], ["outcome"]],
             "Metrics": [{"Name": "Calls", "Unit": "Count"}]},
            {"Namespace": "CRM/AI", "Dimensions": [["feature", "model"]],
             "Metrics": [{"Name": "Latency", "Unit": "Milliseconds"}, {"Name": "InputTokens", "Unit": "Count"},
                         {"Name": "OutputTokens", "Unit": "Count"}]}])
        self.assertIsInstance(line["_aws"]["Timestamp"], int)
        self.assertIsInstance(line["Latency"], int)
        self.assertEqual({k: v for k, v in line.items() if k not in ("_aws", "Latency")},
                         {"feature": "lake-agent", "model": "global.moonshotai.kimi-k3", "outcome": "ok", "Calls": 1,
                          "InputTokens": 1200, "OutputTokens": 80})

    def test_the_line_holds_no_question_sql_or_answer(self):
        _, lines, _ = self.ask(scripted({"sql": QUERY, "purpose": "Counting cases"}, "There is 1 case."))
        text = json.dumps(lines)
        for content in (QUESTION, QUERY, "Counting cases", "There is 1 case", "client_"):
            self.assertNotIn(content, text)

    def test_each_model_turn_is_one_line_with_its_outcome(self):
        cases = [
            ("a query, then the answer", ({"sql": QUERY}, "There is 1 case."), {}, ["ok", "ok"]),
            ("SQL the checks refuse", ({"sql": "DELETE FROM cases"}, {"sql": QUERY}, "There is 1 case."), {},
             ["blocked", "ok", "ok"]),
            ("two statements", ({"sql": QUERY + "; " + QUERY}, "No answer."), {}, ["blocked", "ok"]),
            ("a result that profiles clients", ({"sql": PROFILING}, "Refused."), {},
             ["blocked", "ok"]),
            ("SQL DuckDB cannot run is not blocked", ({"sql": "SELECT nothing FROM cases"}, "No answer."), {}, ["ok", "ok"]),
            ("a number no query returned", ({"sql": QUERY}, "There is 1 case; the other 6 are closed.", "There is 1 case."),
             {}, ["ok", "blocked", "ok"]),
            ("throttled", (ClientError("ThrottlingException"),), {}, ["throttled"]),
            ("over quota", (ClientError("ServiceQuotaExceededException"),), {}, ["throttled"]),
            ("read timed out", (ReadTimeoutError("read timed out"),), {}, ["timeout"]),
            ("model timed out", (ClientError("ModelTimeoutException"),), {}, ["timeout"]),
            ("any other error", (ClientError("ValidationException"),), {}, ["fallback"]),
            ("throttled after a query", ({"sql": QUERY}, ClientError("ThrottlingException")), {}, ["ok", "throttled"]),
        ]
        for name, replies, options, outcomes in cases:
            with self.subTest(name):
                _, lines, _ = self.ask(scripted(*replies), **options)
                self.assertEqual([line["outcome"] for line in lines], outcomes)
                self.assertTrue(all(line["feature"] == "lake-agent" and line["Calls"] == 1 for line in lines))

    def test_a_call_abandoned_at_the_deadline_is_a_timeout(self):
        answer, lines, _ = self.ask(scripted("There is 1 case.", pause=1.0), deadline=0.2)
        self.assertEqual(answer.text, agent.OUT_OF_TIME)
        self.assertEqual([line["outcome"] for line in lines], ["timeout"])
        self.assertIn("Latency", lines[0])
        self.assertNotIn("InputTokens", lines[0])
        time.sleep(1.0)  # the abandoned call finishes in the background and writes nothing more

    def test_an_answer_that_cannot_be_read_is_a_fallback(self):
        _, lines, _ = self.ask(lambda **request: {"usage": {"inputTokens": 5, "outputTokens": 1}})
        self.assertEqual([line["outcome"] for line in lines], ["fallback"])
        self.assertEqual(lines[0]["InputTokens"], 5)

    def test_a_reply_without_usage_has_latency_only(self):
        _, lines, _ = self.ask(lambda **request: {"output": {"message": {"role": "assistant", "content": [{"text": "No."}]}}})
        self.assertEqual([m["Name"] for m in lines[0]["_aws"]["CloudWatchMetrics"][1]["Metrics"]], ["Latency"])
        self.assertNotIn("InputTokens", lines[0])

    def test_eval_runs_write_no_line(self):
        _, lines, written = self.ask(scripted({"sql": QUERY}, "There is 1 case."), metered=False)
        self.assertEqual((lines, written), ([], ""))

    def test_what_counts_as_refused_is_what_run_sql_refuses(self):
        for sql in (QUERY + "; " + QUERY, "DELETE FROM cases", PROFILING):
            with self.assertRaises(ValueError) as caught:
                agent.run_sql(self.duck, sql)
            self.assertIn(str(caught.exception), agent.REFUSED)


class JudgeMetrics(unittest.TestCase):

    def review(self, converse):
        out = io.StringIO()
        saved = {"question": QUESTION, "answer": "There are 4.", "goodSql": ["SELECT 4"]}
        with contextlib.redirect_stdout(out):
            try:
                online.review(saved, "sample", converse)
            except Exception:  # noqa: BLE001 - the answer is left for the next run
                pass
        return lines_of(out)

    def test_each_criterion_judged_is_one_ok_line(self):
        def converse(**request):
            return {"output": {"message": {"content": [{"text": '{"met": true, "why": "because"}'}]}},
                    "usage": {"inputTokens": 300, "outputTokens": 12}}

        lines = self.review(converse)
        self.assertEqual([line["outcome"] for line in lines], ["ok"] * len(online.rubric.ANSWER))
        self.assertEqual({(line["feature"], line["model"]) for line in lines}, {("lake-judge", online.rubric.JUDGE_MODEL)})
        self.assertNotIn(QUESTION, json.dumps(lines))
        self.assertNotIn("because", json.dumps(lines))

    def test_a_reply_with_no_verdict_is_blocked_and_a_failed_call_a_fallback_or_throttled(self):
        no_json = lambda **request: {"output": {"message": {"content": [{"text": "I think so."}]}}}  # noqa: E731
        self.assertEqual([line["outcome"] for line in self.review(no_json)], ["blocked"])
        for error, outcome in ((RuntimeError("Bedrock is down"), "fallback"), (ClientError("ThrottlingException"), "throttled"),
                               (ReadTimeoutError(), "timeout")):
            def broken(**request):
                raise error
            self.assertEqual([line["outcome"] for line in self.review(broken)], [outcome])


class Line(unittest.TestCase):

    def test_metrics_not_measured_are_left_out_with_their_directive(self):
        line = json.loads(ai_metrics.line("lake-agent", "m", "fallback"))
        self.assertEqual(len(line["_aws"]["CloudWatchMetrics"]), 1)
        self.assertEqual(set(line) - {"_aws"}, {"feature", "model", "outcome", "Calls"})
        with self.assertRaises(ValueError):
            ai_metrics.line("lake-agent", "m", "failed")

    def test_a_429_is_throttled(self):
        error = Exception("too many")
        error.response = {"Error": {"Code": "Unknown"}, "ResponseMetadata": {"HTTPStatusCode": 429}}
        self.assertEqual(ai_metrics.outcome_of(error), "throttled")
        self.assertEqual(ai_metrics.outcome_of(TimeoutError()), "timeout")
        self.assertEqual(ai_metrics.outcome_of(agent.CallTimeout()), "timeout")
        self.assertEqual(ai_metrics.outcome_of(RuntimeError()), "fallback")


if __name__ == "__main__":
    unittest.main()

import contextlib
import io
import json
import unittest

from reader import ai_metrics, extract, handler
from test_handler import BILL, PDF, ClientError, FakeS3, FakeSqs, batch, s3_event

SECRET = "Tan Wei Ming"  # on the document and in the model's answer, never in a metric line


class ReadTimeoutError(Exception):
    """Named like botocore's."""


class FakeBedrock:
    """Answers or raises in turn, as Converse would."""

    def __init__(self, *replies):
        self.replies = list(replies)

    def converse(self, **request):
        reply = self.replies.pop(0)
        if isinstance(reply, Exception):
            raise reply
        return {"output": {"message": {"role": "assistant", "content": [{"text": reply}]}},
                "usage": {"inputTokens": 420, "outputTokens": 35, "totalTokens": 455}}


def read(*replies, key="cases/c1/a1"):
    """(result sent, metric lines written) for one file read with a metered model giving `replies`."""
    out, sqs = io.StringIO(), FakeSqs()
    model = handler.bedrock_model(FakeBedrock(*replies), "apac.amazon.nova-pro-v1:0", metered=True)
    with contextlib.redirect_stdout(out):
        response = handler.process(batch(json.dumps({"bucket": "docs", "key": key})),
                                   FakeS3({key: (PDF + SECRET.encode(), "application/pdf")}), model, sqs, "readings-url",
                                   "apac.amazon.nova-pro-v1:0")
    sent = sqs.sent[0][1] if sqs.sent else response
    return sent, [json.loads(line) for line in out.getvalue().splitlines()]


class MetricLineTest(unittest.TestCase):

    def test_a_used_reading_is_one_ok_line_in_embedded_metric_format(self):
        out = io.StringIO()
        model = handler.bedrock_model(FakeBedrock(BILL), "apac.amazon.nova-pro-v1:0", metered=True)
        with contextlib.redirect_stdout(out):
            handler.process(batch(s3_event("pdf")), FakeS3({"pdf": (PDF, "application/pdf")}), model, FakeSqs(),
                            "readings-url", "apac.amazon.nova-pro-v1:0")
        text = out.getvalue()
        self.assertEqual(text.count("\n"), 1)
        self.assertTrue(text.startswith('{"_aws":'), "the log event is the JSON object itself")
        line = json.loads(text)
        self.assertEqual(line["_aws"]["CloudWatchMetrics"], [
            {"Namespace": "CRM/AI", "Dimensions": [["feature", "outcome"], ["outcome"]],
             "Metrics": [{"Name": "Calls", "Unit": "Count"}]},
            {"Namespace": "CRM/AI", "Dimensions": [["feature", "model"]],
             "Metrics": [{"Name": "Latency", "Unit": "Milliseconds"}, {"Name": "InputTokens", "Unit": "Count"},
                         {"Name": "OutputTokens", "Unit": "Count"}]}])
        self.assertIsInstance(line["_aws"]["Timestamp"], int)
        self.assertEqual({k: v for k, v in line.items() if k not in ("_aws", "Latency")},
                         {"feature": "document-reading", "model": "apac.amazon.nova-pro-v1:0", "outcome": "ok", "Calls": 1,
                          "InputTokens": 420, "OutputTokens": 35})
        self.assertIsInstance(line["Latency"], int)

    def test_the_line_holds_no_prompt_document_or_answer(self):
        _, lines = read(json.dumps({"kind": "UTILITY_BILL", "names": [SECRET]}))
        text = json.dumps(lines)
        for content in (SECRET, extract.INSTRUCTION, extract.SYSTEM_PROMPT[:40], "UTILITY_BILL", "cases/c1/a1"):
            self.assertNotIn(content, text)

    def test_each_outcome(self):
        cases = [
            ("ok", (BILL,), ["ok"]),
            ("unusable twice", ("no json", "still none"), ["blocked", "blocked"]),
            ("unusable, then used", ("no json", BILL), ["blocked", "ok"]),
            ("throttled", (ClientError("ThrottlingException"),), ["throttled"]),
            ("quota", (ClientError("ServiceQuotaExceededException"),), ["throttled"]),
            ("timed out", (ReadTimeoutError("read timed out"),), ["timeout"]),
            ("model timed out", (ClientError("ModelTimeoutException"),), ["timeout"]),
            ("refused", (ClientError("ValidationException"),), ["fallback"]),
            ("unusable, then throttled", ("no json", ClientError("ThrottlingException")), ["blocked", "throttled"]),
        ]
        for name, replies, outcomes in cases:
            with self.subTest(name):
                _, lines = read(*replies)
                self.assertEqual([line["outcome"] for line in lines], outcomes)
                self.assertTrue(all(line["feature"] == "document-reading" and line["Calls"] == 1 for line in lines))

    def test_a_failed_call_has_latency_but_no_tokens(self):
        _, lines = read(ClientError("ValidationException"))
        self.assertIn("Latency", lines[0])
        self.assertNotIn("InputTokens", lines[0])
        self.assertEqual([m["Name"] for m in lines[0]["_aws"]["CloudWatchMetrics"][1]["Metrics"]], ["Latency"])

    def test_onboarding_reads_are_counted_the_same(self):
        id_card = json.dumps({"kind": "ID_CARD", "names": [SECRET], "identityNumber": "S1234567D"})
        sent, lines = read(id_card, key="onboarding/client1/doc-1")
        self.assertEqual(sent["identityNumberStatus"], "READ")
        self.assertEqual([line["outcome"] for line in lines], ["ok"])
        self.assertNotIn("1234567", json.dumps(lines))

    def test_files_never_sent_to_the_model_write_no_line(self):
        out = io.StringIO()
        model = handler.bedrock_model(FakeBedrock(), "m", metered=True)
        with contextlib.redirect_stdout(out):
            handler.process(batch(s3_event("zip")), FakeS3({"zip": (b"PK", "application/zip")}), model, FakeSqs(),
                            "readings-url", "m")
        self.assertEqual(out.getvalue(), "")

    def test_an_unmetered_model_writes_nothing(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            extract.read(handler.bedrock_model(FakeBedrock(BILL), "m"), PDF, "application/pdf")
        self.assertEqual(out.getvalue(), "")

    def test_metrics_not_measured_are_left_out_with_their_directive(self):
        line = json.loads(ai_metrics.line("document-reading", "m", "fallback"))
        self.assertEqual(len(line["_aws"]["CloudWatchMetrics"]), 1)
        self.assertNotIn("Latency", line)
        with self.assertRaises(ValueError):
            ai_metrics.line("document-reading", "m", "failed")

    def test_a_429_is_throttled(self):
        error = Exception("too many")
        error.response = {"Error": {"Code": "Unknown"}, "ResponseMetadata": {"HTTPStatusCode": 429}}
        self.assertEqual(ai_metrics.outcome_of(error), "throttled")
        self.assertEqual(ai_metrics.outcome_of(TimeoutError()), "timeout")
        self.assertEqual(ai_metrics.outcome_of(RuntimeError()), "fallback")


if __name__ == "__main__":
    unittest.main()

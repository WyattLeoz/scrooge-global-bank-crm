import io
import json
import unittest

from reader import handler

BILL = json.dumps({"kind": "UTILITY_BILL", "names": ["Tan Wei Ming"]})


class ClientError(Exception):
    """Shaped like botocore's ClientError, which carries the AWS error code in response."""

    def __init__(self, code):
        super().__init__(code)
        self.response = {"Error": {"Code": code}}


class FakeS3:
    def __init__(self, files):
        self.files = files

    def head_object(self, Bucket, Key):
        if Key not in self.files:
            raise ClientError("404")
        content, mime_type = self.files[Key]
        return {"ContentType": mime_type, "ContentLength": len(content)}

    def get_object(self, Bucket, Key):
        return {"Body": io.BytesIO(self.files[Key][0])}


class FakeSqs:
    def __init__(self):
        self.sent = []

    def send_message(self, QueueUrl, MessageBody):
        self.sent.append((QueueUrl, json.loads(MessageBody)))


def s3_event(*keys):
    return json.dumps({"Records": [{"eventName": "ObjectCreated:Put", "s3": {"bucket": {"name": "docs"}, "object": {"key": k}}}
                                   for k in keys]})


def batch(*bodies):
    return {"Records": [{"messageId": f"m{i}", "body": body} for i, body in enumerate(bodies)]}


class ProcessTest(unittest.TestCase):

    def run_batch(self, event, files, model):
        sqs = FakeSqs()
        response = handler.process(event, FakeS3(files), model, sqs, "readings-url", "test-model")
        return response, [body for _, body in sqs.sent]

    def test_a_new_file_is_read_and_its_result_sent_by_key(self):
        response, sent = self.run_batch(batch(s3_event("cases/c1/a%2B1")), {"cases/c1/a+1": (b"%PDF", "application/pdf")},
                                        lambda system, content: BILL)
        self.assertEqual(response, {"batchItemFailures": []})
        self.assertEqual(len(sent), 1)
        self.assertEqual(sent[0]["key"], "cases/c1/a+1")
        self.assertEqual(sent[0]["status"], "READ")
        self.assertEqual(sent[0]["extraction"]["names"], ["Tan Wei Ming"])
        self.assertEqual(sent[0]["model"], "test-model")

    def test_a_service_can_ask_for_a_file_to_be_read_again(self):
        _, sent = self.run_batch(batch(json.dumps({"bucket": "docs", "key": "cases/c1/a1"})),
                                 {"cases/c1/a1": (b"x", "image/png")}, lambda system, content: BILL)
        self.assertEqual(sent[0]["status"], "READ")

    def test_a_service_can_specify_readings_queue_url(self):
        sqs = FakeSqs()
        event = batch(json.dumps({"bucket": "docs", "key": "cases/c1/a1", "readingsQueueUrl": "custom-queue"}))
        response = handler.process(event, FakeS3({"cases/c1/a1": (b"x", "image/png")}),
                                   lambda system, content: BILL, sqs, "readings-url", "test-model")
        self.assertEqual(response, {"batchItemFailures": []})
        self.assertEqual(sqs.sent[0][0], "custom-queue")

    def test_onboarding_key_routes_to_onboarding_queue_env(self):
        import os
        os.environ["ONBOARDING_READINGS_QUEUE_URL"] = "onboarding-queue"
        try:
            sqs = FakeSqs()
            event = batch(json.dumps({"bucket": "docs", "key": "onboarding/client1/doc-id"}))
            response = handler.process(event, FakeS3({"onboarding/client1/doc-id": (b"x", "image/png")}),
                                       lambda system, content: BILL, sqs, "readings-url", "test-model")
            self.assertEqual(response, {"batchItemFailures": []})
            self.assertEqual(sqs.sent[0][0], "onboarding-queue")
        finally:
            del os.environ["ONBOARDING_READINGS_QUEUE_URL"]

    def test_files_that_cannot_be_read_still_get_a_result(self):
        files = {"zip": (b"PK", "application/zip"), "pdf": (b"%PDF", "application/pdf")}
        _, sent = self.run_batch(batch(s3_event("zip"), s3_event("pdf")), files, lambda system, content: "no json")
        self.assertEqual([(s["key"], s["status"]) for s in sent], [("zip", "UNSUPPORTED"), ("pdf", "FAILED")])
        self.assertNotIn("extraction", sent[0])

    def test_a_bedrock_outage_is_tried_again_and_other_bedrock_errors_are_a_failed_read(self):
        def throttled(system, content):
            raise ClientError("ThrottlingException")

        def refused(system, content):
            raise ClientError("ValidationException")

        files = {"pdf": (b"%PDF", "application/pdf")}
        response, sent = self.run_batch(batch(s3_event("pdf")), files, throttled)
        self.assertEqual(response, {"batchItemFailures": [{"itemIdentifier": "m0"}]})
        self.assertEqual(sent, [])

        response, sent = self.run_batch(batch(s3_event("pdf")), files, refused)
        self.assertEqual(response, {"batchItemFailures": []})
        self.assertEqual(sent[0]["status"], "FAILED")

    def test_a_timeout_or_lost_connection_is_tried_again(self):
        class ReadTimeoutError(Exception):
            """Named like botocore's, which carries no AWS error code."""

        def slow(system, content):
            raise ReadTimeoutError("read timed out")

        response, sent = self.run_batch(batch(s3_event("pdf")), {"pdf": (b"%PDF", "application/pdf")}, slow)
        self.assertEqual(response, {"batchItemFailures": [{"itemIdentifier": "m0"}]})
        self.assertEqual(sent, [])

    def test_a_file_no_longer_stored_gets_a_result_saying_so(self):
        response, sent = self.run_batch(batch(s3_event("gone")), {}, lambda system, content: BILL)
        self.assertEqual(response, {"batchItemFailures": []})
        self.assertEqual([(s["key"], s["status"], s["detail"]) for s in sent], [("gone", "FAILED", handler.GONE_DETAIL)])

    def test_a_storage_error_other_than_a_missing_file_is_tried_again(self):
        class DeniedS3(FakeS3):
            def head_object(self, Bucket, Key):
                raise ClientError("AccessDenied")

        sqs = FakeSqs()
        response = handler.process(batch(s3_event("pdf")), DeniedS3({}), lambda s, c: BILL, sqs, "readings-url", "test-model")
        self.assertEqual(response, {"batchItemFailures": [{"itemIdentifier": "m0"}]})

    def test_messages_naming_no_file_are_not_tried_again(self):
        response, sent = self.run_batch(batch("not json", json.dumps({"Event": "s3:TestEvent"})), {}, lambda system, content: BILL)
        self.assertEqual(response, {"batchItemFailures": []})
        self.assertEqual(sent, [])


if __name__ == "__main__":
    unittest.main()

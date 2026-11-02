import io
import json
import unittest

from reader import handler

BILL = json.dumps({"kind": "UTILITY_BILL", "names": ["Tan Wei Ming"]})
PDF = b"%PDF-1.7\n%\xe2\xe3\xcf\xd3\n"  # what a real file of each type starts with
PNG = b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR"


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
        response, sent = self.run_batch(batch(s3_event("cases/c1/a%2B1")), {"cases/c1/a+1": (PDF, "application/pdf")},
                                        lambda system, content: BILL)
        self.assertEqual(response, {"batchItemFailures": []})
        self.assertEqual(len(sent), 1)
        self.assertEqual(sent[0]["key"], "cases/c1/a+1")
        self.assertEqual(sent[0]["status"], "READ")
        self.assertEqual(sent[0]["extraction"]["names"], ["Tan Wei Ming"])
        self.assertEqual(sent[0]["model"], "test-model")

    def test_a_service_can_ask_for_a_file_to_be_read_again(self):
        _, sent = self.run_batch(batch(json.dumps({"bucket": "docs", "key": "cases/c1/a1"})),
                                 {"cases/c1/a1": (PNG, "image/png")}, lambda system, content: BILL)
        self.assertEqual(sent[0]["status"], "READ")

    def test_a_service_can_specify_readings_queue_url(self):
        sqs = FakeSqs()
        event = batch(json.dumps({"bucket": "docs", "key": "cases/c1/a1", "readingsQueueUrl": "custom-queue"}))
        response = handler.process(event, FakeS3({"cases/c1/a1": (PNG, "image/png")}),
                                   lambda system, content: BILL, sqs, "readings-url", "test-model")
        self.assertEqual(response, {"batchItemFailures": []})
        self.assertEqual(sqs.sent[0][0], "custom-queue")

    def test_onboarding_key_routes_to_onboarding_queue_env(self):
        import os
        os.environ["ONBOARDING_READINGS_QUEUE_URL"] = "onboarding-queue"
        try:
            sqs = FakeSqs()
            event = batch(json.dumps({"bucket": "docs", "key": "onboarding/client1/doc-id"}))
            response = handler.process(event, FakeS3({"onboarding/client1/doc-id": (PNG, "image/png")}),
                                       lambda system, content: BILL, sqs, "readings-url", "test-model")
            self.assertEqual(response, {"batchItemFailures": []})
            self.assertEqual(sqs.sent[0][0], "onboarding-queue")
        finally:
            del os.environ["ONBOARDING_READINGS_QUEUE_URL"]

    def test_files_that_cannot_be_read_still_get_a_result(self):
        files = {"zip": (b"PK", "application/zip"), "pdf": (PDF, "application/pdf")}
        _, sent = self.run_batch(batch(s3_event("zip"), s3_event("pdf")), files, lambda system, content: "no json")
        self.assertEqual([(s["key"], s["status"]) for s in sent], [("zip", "UNSUPPORTED"), ("pdf", "FAILED")])
        self.assertNotIn("extraction", sent[0])

    def test_a_file_whose_contents_are_not_its_type_is_not_read(self):
        def never(system, content):
            raise AssertionError("the model must not see it")

        files = {"exe": (b"MZ\x90\x00\x03 a program", "image/png"), "fake-pdf": (b"<html>not a pdf", "application/pdf"),
                 "webp": (b"RIFF\x24\x00\x00\x00WEBPVP8 ", "image/webp"), "gif": (b"GIF89a\x01\x00", "image/gif"),
                 "jpeg": (b"\xff\xd8\xff\xe0\x00\x10JFIF", "image/jpeg")}
        _, sent = self.run_batch(batch(s3_event("exe"), s3_event("fake-pdf")), files, never)
        self.assertEqual([(s["key"], s["status"]) for s in sent], [("exe", "UNSUPPORTED"), ("fake-pdf", "UNSUPPORTED")])
        self.assertEqual(sent[0]["detail"], "The file is labelled a PNG image, but its contents are not one")
        _, sent = self.run_batch(batch(s3_event("webp"), s3_event("gif"), s3_event("jpeg")), files, lambda system, content: BILL)
        self.assertEqual([s["status"] for s in sent], ["READ", "READ", "READ"])

    def test_a_bedrock_outage_is_tried_again_and_other_bedrock_errors_are_a_failed_read(self):
        def throttled(system, content):
            raise ClientError("ThrottlingException")

        def refused(system, content):
            raise ClientError("ValidationException")

        files = {"pdf": (PDF, "application/pdf")}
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

        response, sent = self.run_batch(batch(s3_event("pdf")), {"pdf": (PDF, "application/pdf")}, slow)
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



ID_CARD = json.dumps({"kind": "ID_CARD", "names": ["Tan Wei Ming"], "identityNumber": "S1234567D",
                      "notes": ["S1234567D"]})


class IdentityNumberTest(unittest.TestCase):

    def run_batch(self, key, model, content=(PNG, "image/png")):
        sqs = FakeSqs()
        with self.assertLogs(level="DEBUG") as logs:
            handler.log.debug("captured")  # assertLogs needs at least one record
            response = handler.process(batch(json.dumps({"bucket": "docs", "key": key})), FakeS3({key: content}), model, sqs,
                                       "readings-url", "test-model")
        self.assertEqual(response, {"batchItemFailures": []})
        self.assertNotIn("1234567", "\n".join(logs.output), "the number is never logged")
        return sqs.sent[0][1]

    def test_onboarding_and_client_files_carry_the_number_beside_a_masked_extraction(self):
        for key in ("onboarding/client1/doc-1", "clients/client1/doc-2"):
            with self.subTest(key):
                sent = self.run_batch(key, lambda system, content: ID_CARD)
                self.assertEqual(sent["status"], "READ")
                self.assertEqual(sent["identityNumber"], "S1234567D")
                self.assertEqual(sent["identityNumberStatus"], "READ")
                self.assertNotIn("1234567", json.dumps(sent["extraction"]))
                self.assertNotIn("identityNumber", sent["extraction"])

    def test_a_misread_number_is_reported_by_status_alone(self):
        misread = json.dumps({**json.loads(ID_CARD), "identityNumber": "S1234567A"})
        sent = self.run_batch("onboarding/client1/doc-1", lambda system, content: misread)
        self.assertEqual((sent["identityNumber"], sent["identityNumberStatus"]), (None, "INVALID_CHECKSUM"))

    def test_an_onboarding_file_that_could_not_be_read_has_no_number(self):
        sent = self.run_batch("onboarding/client1/doc-1", lambda system, content: "no json")
        self.assertEqual(sent["status"], "FAILED")
        self.assertEqual((sent["identityNumber"], sent["identityNumberStatus"]), (None, "NOT_FOUND"))

    def test_case_desk_files_never_get_identity_fields(self):
        prompts = []

        def model(system, content):
            prompts.append(system)
            return ID_CARD

        sent = self.run_batch("cases/c1/a1", model)
        self.assertNotIn("identityNumber", sent)
        self.assertNotIn("identityNumberStatus", sent)
        self.assertNotIn("1234567", json.dumps(sent))
        self.assertNotIn("identityNumber", prompts[0])


if __name__ == "__main__":
    unittest.main()

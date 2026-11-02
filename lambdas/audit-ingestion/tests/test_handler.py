import json
import sys
import types
import unittest
from copy import deepcopy

conditions = types.ModuleType("boto3.dynamodb.conditions")


class Attr:
    def __init__(self, name):
        self.name = name

    def not_exists(self):
        return ("not_exists", self.name)


conditions.Attr = Attr
sys.modules.setdefault("boto3", types.ModuleType("boto3"))
sys.modules.setdefault("boto3.dynamodb", types.ModuleType("boto3.dynamodb"))
sys.modules.setdefault("boto3.dynamodb.conditions", conditions)

from audit_ingestion import handler


class ConditionalFailure(Exception):
    pass


class FakeExceptions:
    ConditionalCheckFailedException = ConditionalFailure


class FakeClient:
    exceptions = FakeExceptions()


class FakeMeta:
    client = FakeClient()


class FakeTable:
    meta = FakeMeta()

    def __init__(self):
        self.items = {}

    def put_item(self, Item, ConditionExpression):
        event_id = Item["event_id"]
        if event_id in self.items:
            raise ConditionalFailure()
        self.items[event_id] = deepcopy(Item)

    def get_item(self, Key, ConsistentRead):
        item = self.items.get(Key["event_id"])
        if item is None:
            return {}
        return {"Item": deepcopy(item)}


def envelope(**overrides):
    detail = {
        "schemaVersion": 1,
        "eventId": "1392d6a0-bd52-48b3-a3c7-d29cf5d87a0c",
        "idempotencyKey": "case-status:1392d6a0",
        "legalEntityId": "sg",
        "correlationId": "corr-123",
        "actorId": "agent@example.com",
        "clientId": "4cb8d49c-6e09-4c51-9b40-b91991554dc1",
        "caseId": "39417f9f-e800-416c-bdfc-c39b4c84aedc",
        "action": "CASE_STATUS_CHANGED",
        "outcome": "SUCCEEDED",
        "occurredAt": "2026-10-27T07:44:19.089Z",
    }
    detail.update(overrides)
    return {
        "detail-type": "CRM Audit Event",
        "source": "crm.client-request-case-management",
        "detail": detail,
    }


class HandlerTest(unittest.TestCase):
    def setUp(self):
        self.table = FakeTable()
        handler._table = self.table

    def tearDown(self):
        handler._table = None

    def test_appends_safe_metadata_in_existing_table_shape(self):
        result = handler.handler(
            {"Records": [{"messageId": "one", "body": json.dumps(envelope())}]}, None
        )

        self.assertEqual({"batchItemFailures": []}, result)
        item = next(iter(self.table.items.values()))
        self.assertEqual("CLIENT_REQUEST_CASE_MANAGEMENT", item["source_service"])
        self.assertEqual("NONE", item["payload_kind"])
        self.assertEqual("2026-10-27T07:44:19.089000000Z", item["occurred_at"])
        self.assertNotIn("payload", item)

    def test_appends_a_partially_successful_import_run_as_its_own_outcome(self):
        message = envelope(
            action="TRANSACTION_IMPORT_COMPLETED",
            outcome="PARTIALLY_SUCCESSFUL",
            actorId="SYSTEM",
        )
        message["source"] = "crm.client-management"
        del message["detail"]["clientId"], message["detail"]["caseId"]

        result = handler.handler({"Records": [{"messageId": "one", "body": json.dumps(message)}]}, None)

        self.assertEqual({"batchItemFailures": []}, result)
        item = next(iter(self.table.items.values()))
        self.assertEqual("PARTIALLY_SUCCESSFUL", item["outcome"])
        self.assertNotIn("reason_code", item)

    def test_rejects_an_unknown_outcome(self):
        with self.assertRaises(ValueError):
            handler._item_from(envelope(outcome="PARTIAL"))

    def test_identical_delivery_is_idempotent(self):
        record = {"messageId": "one", "body": json.dumps(envelope())}
        handler.handler({"Records": [record]}, None)

        result = handler.handler({"Records": [record]}, None)

        self.assertEqual({"batchItemFailures": []}, result)
        self.assertEqual(1, len(self.table.items))

    def test_preserves_nanoseconds_for_java_producer_digests(self):
        item = handler._item_from(envelope(occurredAt="2026-10-27T07:44:19.089123456Z"))
        self.assertEqual("2026-10-27T07:44:19.089123456Z", item["occurred_at"])

    def test_checks_producer_digest(self):
        message = envelope()
        item = handler._item_from(message)
        message["detail"]["contentDigest"] = item["content_digest"]
        self.assertEqual(item, handler._item_from(message))
        message["detail"]["actorId"] = "someone-else"
        with self.assertRaises(ValueError):
            handler._item_from(message)

    def test_conflicting_event_id_is_retried(self):
        first = {"messageId": "one", "body": json.dumps(envelope())}
        second = {
            "messageId": "two",
            "body": json.dumps(envelope(action="CASE_REPLY_SENT")),
        }
        handler.handler({"Records": [first]}, None)

        result = handler.handler({"Records": [second]}, None)

        self.assertEqual({"batchItemFailures": [{"itemIdentifier": "two"}]}, result)

    def test_retry_across_legacy_writer_rollout_preserves_history(self):
        item = handler._item_from(envelope())
        legacy = deepcopy(item)
        legacy["payload_kind"] = "ENCRYPTED"
        legacy["content_digest"] = "legacy-digest-covering-ciphertext"
        self.table.items[item["event_id"]] = legacy
        handler._append(item)
        self.assertEqual(legacy, self.table.items[item["event_id"]])

    def test_rejects_payload_fields_without_retrying_valid_siblings(self):
        unsafe = envelope(payload={"message": "customer content"})
        result = handler.handler(
            {
                "Records": [
                    {"messageId": "bad", "body": json.dumps(unsafe)},
                    {"messageId": "good", "body": json.dumps(envelope())},
                ]
            },
            None,
        )

        self.assertEqual(
            {"batchItemFailures": [{"itemIdentifier": "bad"}]}, result
        )
        self.assertEqual(1, len(self.table.items))


if __name__ == "__main__":
    unittest.main()

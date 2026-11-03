import hashlib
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


def lake_envelope(**overrides):
    detail = {
        "schemaVersion": 1,
        "eventId": "6f0c1d1e-3b8a-4f57-9a43-0c2e7d1b5a90",
        "idempotencyKey": "lake-question:abc123",
        "legalEntityId": "sg",
        "correlationId": "abc123",
        "actorId": "3f2b8c1e-7a44-4c1d-9e0f-1a2b3c4d5e6f",
        "action": "LAKE_QUESTION_ASKED",
        "outcome": "SUCCEEDED",
        "occurredAt": "2026-11-03T02:00:00Z",
        "details": {"answerId": "abc123", "dataVersion": "2026-11-03T01:45:00Z", "tables": "cases,clients",
                    "queries": 2, "rows": 14, "cached": False},
    }
    detail.update(overrides)
    return {"detail-type": "CRM Audit Event", "source": "crm.lake-exporter", "detail": detail}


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

    def test_accepts_a_client_management_verification_link_event(self):
        event = envelope(action="CLIENT_VERIFICATION_LINK_SENT", caseId=None)
        del event["detail"]["caseId"]
        event["source"] = "crm.client-management"

        result = handler.handler({"Records": [{"messageId": "one", "body": json.dumps(event)}]}, None)

        self.assertEqual({"batchItemFailures": []}, result)
        item = next(iter(self.table.items.values()))
        self.assertEqual("CLIENT_MANAGEMENT", item["source_service"])
        self.assertEqual("CLIENT_VERIFICATION_LINK_SENT", item["action"])
        self.assertEqual("NONE", item["payload_kind"])

    def test_accepts_the_client_erasure_events_with_ids_only(self):
        erased = envelope(action="CLIENT_ERASED", caseId=None)
        del erased["detail"]["caseId"]
        erased["source"] = "crm.client-management"
        cases = envelope(action="CASE_CLIENT_DATA_ERASED", caseId=None, actorId="system",
                         eventId="6b0e4a8e-2f11-4c39-9d0f-6a1b2c3d4e5f", idempotencyKey="client-erasure:4cb8d49c")
        del cases["detail"]["caseId"]

        result = handler.handler({"Records": [
            {"messageId": "one", "body": json.dumps(erased)},
            {"messageId": "two", "body": json.dumps(cases)},
        ]}, None)

        self.assertEqual({"batchItemFailures": []}, result)
        actions = sorted(item["action"] for item in self.table.items.values())
        self.assertEqual(["CASE_CLIENT_DATA_ERASED", "CLIENT_ERASED"], actions)
        self.assertTrue(all(item["payload_kind"] == "NONE" for item in self.table.items.values()))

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

    def test_accepts_the_lake_with_its_details(self):
        message = lake_envelope()
        result = handler.handler({"Records": [{"messageId": "one", "body": json.dumps(message)}]}, None)

        self.assertEqual({"batchItemFailures": []}, result)
        item = next(iter(self.table.items.values()))
        self.assertEqual("LAKE_EXPORTER", item["source_service"])
        self.assertEqual("LAKE_QUESTION_ASKED", item["action"])
        self.assertEqual(message["detail"]["details"], item["details"])
        self.assertNotIn("source_resource_partition", item)

    def test_details_are_covered_by_the_digest(self):
        message = lake_envelope()
        item = handler._item_from(message)
        message["detail"]["contentDigest"] = item["content_digest"]
        self.assertEqual(item, handler._item_from(message))
        message["detail"]["details"]["rows"] = 99
        with self.assertRaises(ValueError):
            handler._item_from(message)

    def test_an_event_without_details_keeps_the_digest_it_had_before_details_existed(self):
        item = handler._item_from(envelope())
        self.assertNotIn("details", item)
        self.assertEqual("e70bd00c80ca649e3440f4a4b73618308e1887f8af2183f498dd5e0d98a77623", item["content_digest"])

    def test_details_cannot_carry_a_sentence(self):
        for details in (
            {"question": "How many cases are open?"},
            {"note": "client called twice"},
            {"Rows": 3},
            {"rows": -1},
            {"rows": 1.5},
            {"tables": ["cases"]},
            {},
            {f"k{n}": n for n in range(13)},
        ):
            with self.subTest(details=details), self.assertRaises(ValueError):
                handler._item_from(lake_envelope(details=details))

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

    def test_accepts_every_case_desk_action_and_the_old_catch_all(self):
        actions = [
            "CASE_EDITED",
            "CASE_PRIORITY_RULES_SAVED",
            "CASE_PRIORITY_RULES_RESET",
            "CASE_PRIORITY_RULES_DRAFTED_BY_AI",
            "CASE_REPLY_DRAFTED",
            "CASE_MAILBOX_CONNECTED",
            "CASE_MAILBOX_DISCONNECTED",
            "CASE_CALENDAR_CONNECTED",
            "CASE_CALENDAR_DISCONNECTED",
            "CASE_DOCUMENT_READ_REQUESTED",
            "CASE_DOCUMENT_CHECKED",
            "CASE_ATTACHMENT_DOWNLOADED",
            "CASE_DUE_DATE_CHANGED",
            "CASE_CATEGORY_CHANGED",
            "CASE_CATEGORY_CONFIRMED",
            "CASE_MERGED",
            "CASE_MARKED_NOT_REPEAT",
            "CASE_HANDED_OVER",
            "CASE_CHECK_IN_HANDED_OVER",
        ]
        for action in actions:
            with self.subTest(action=action):
                item = handler._item_from(envelope(action=action))
                self.assertEqual(action, item["action"])

    def test_actions_without_a_case_or_client_are_kept(self):
        item = handler._item_from(
            envelope(action="CASE_PRIORITY_RULES_SAVED", clientId=None, caseId=None)
        )
        self.assertNotIn("source_resource_partition", item)
        self.assertNotIn("case_id", item)

    def test_stores_origin_and_covers_it_in_the_digest(self):
        plain = handler._item_from(envelope(action="CASE_CREATED"))
        proposed = handler._item_from(envelope(action="CASE_CREATED", origin="AI_PROPOSED"))

        self.assertEqual("AI_PROPOSED", proposed["origin"])
        self.assertNotIn("origin", plain)
        self.assertNotEqual(plain["content_digest"], proposed["content_digest"])

    def test_an_event_without_origin_keeps_its_old_digest(self):
        # The digest an older producer computed, with no origin field.
        detail = envelope()["detail"]
        canonical = {
            "schemaVersion": 1,
            "eventId": detail["eventId"],
            "idempotencyKey": detail["idempotencyKey"],
            "sourceService": "CLIENT_REQUEST_CASE_MANAGEMENT",
            "legalEntityId": "sg",
            "correlationId": detail["correlationId"],
            "actorId": detail["actorId"],
            "userId": None,
            "clientId": detail["clientId"],
            "accountId": None,
            "transactionId": None,
            "caseId": detail["caseId"],
            "action": detail["action"],
            "outcome": "SUCCEEDED",
            "reasonCode": None,
            "occurredAt": "2026-10-27T07:44:19.089000000Z",
        }
        expected = hashlib.sha256(
            json.dumps(canonical, sort_keys=True, separators=(",", ":")).encode("utf-8")
        ).hexdigest()
        self.assertEqual(expected, handler._item_from(envelope())["content_digest"])

    def test_accepts_every_client_memory_action_with_its_reason(self):
        cases = [
            ("CASE_CLIENT_MEMORY_DEBRIEF_ANSWERED", "agent-1", "DEBRIEFED"),
            ("CASE_CLIENT_MEMORY_DEBRIEF_ANSWERED", "agent-1", "DISMISSED"),
            ("CASE_CLIENT_MEMORY_SPEECH_STARTED", "agent-1", None),
            ("CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_READ", "agent-1", None),
            ("CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_PURGED", "system", "DEBRIEF_ANSWERED"),
            ("CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_PURGED", "system", "KEPT_48_HOURS"),
            # Client Memory's calendar is Case Desk's one connection, so it reuses F4's action.
            ("CASE_CALENDAR_CONNECTED", "agent-1", None),
        ]
        for action, actor, reason in cases:
            with self.subTest(action=action, reason=reason):
                item = handler._item_from(
                    envelope(action=action, actorId=actor, reasonCode=reason, caseId=None)
                )
                self.assertEqual(action, item["action"])
                self.assertEqual(actor, item["actor_id"])
                self.assertEqual(reason, item.get("reason_code"))
                self.assertNotIn("case_id", item)

    def test_accepts_client_reminder_actions_from_client_management(self):
        for action in [
            "CLIENT_REMINDER_COMPLETED",
            "CLIENT_REMINDER_SNOOZED",
            "CLIENT_REMINDER_REOPENED",
        ]:
            with self.subTest(action=action):
                event = envelope(action=action, caseId=None)
                event["source"] = "crm.client-management"
                item = handler._item_from(event)
                self.assertEqual("CLIENT_MANAGEMENT", item["source_service"])
                self.assertEqual(action, item["action"])

    def test_rejects_an_origin_that_is_not_a_code(self):
        for origin in ["ai proposed", "", 7, "A" * 41]:
            with self.subTest(origin=origin):
                with self.assertRaises(ValueError):
                    handler._item_from(envelope(origin=origin))


if __name__ == "__main__":
    unittest.main()

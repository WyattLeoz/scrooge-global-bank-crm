import base64
import gzip
import json
import os
import unittest

from sign_in_events import handler

QUEUE_URL = "https://sqs.ap-southeast-1.amazonaws.com/123456789012/crm-dev-sign-in-events"
USER = "6f1c1f9e-0d7f-4c55-8a51-0f2b8f1f3c11"


class FakeSqs:
    def __init__(self, fail=False):
        self.sent = []
        self.fail = fail

    def send_message(self, QueueUrl, MessageBody):
        if self.fail:
            raise RuntimeError("unavailable")
        self.sent.append((QueueUrl, json.loads(MessageBody), MessageBody))
        return {"MessageId": str(len(self.sent))}


def activity(**overrides):
    """A user-activity record shaped like AWS's documented example."""
    message = {
        "version": "1",
        "eventId": "a1b2c3d4-5678-90ab-cdef-EXAMPLE11111",
        "eventType": "SignIn",
        "userSub": "a1b2c3d4-5678-90ab-cdef-EXAMPLE22222",
        "userName": USER,
        "userPoolId": "ap-southeast-1_EXAMPLE",
        "clientId": "1example23456789",
        "creationDate": "Wed Jul 17 17:25:55 UTC 2024",
        "eventResponse": "Fail",
        "riskLevel": "",
        "riskDecision": "PASS",
        "challenges": [{"challengeName": "Password", "challengeResponse": "Failure"}],
        "deviceName": "Chrome 126, Windows 10",
        "ipAddress": "192.0.2.1",
        "requestId": "a1b2c3d4-5678-90ab-cdef-EXAMPLE33333",
        "idpName": "",
        "compromisedCredentialDetected": "false",
        "city": "Seattle",
        "country": "United States",
        "hasContextData": "true",
    }
    message.update(overrides)
    return {
        "eventTimestamp": "1721237155677",
        "eventSource": "USER_ACTIVITY",
        "logLevel": "INFO",
        "message": message,
        "logSourceId": {"userPoolId": "ap-southeast-1_EXAMPLE"},
    }


def subscription(*records, message_type="DATA_MESSAGE"):
    payload = {
        "messageType": message_type,
        "owner": "123456789012",
        "logGroup": "/aws/vendedlogs/cognito/crm-dev/user-activity",
        "logStream": "stream",
        "subscriptionFilters": ["failed-sign-ins"],
        "logEvents": [
            {"id": str(index), "timestamp": 1721237155677, "message": json.dumps(record)}
            for index, record in enumerate(records)
        ],
    }
    data = base64.b64encode(gzip.compress(json.dumps(payload).encode("utf-8"))).decode("ascii")
    return {"awslogs": {"data": data}}


class HandlerTest(unittest.TestCase):
    def setUp(self):
        self.sqs = FakeSqs()
        handler._sqs = self.sqs
        os.environ["QUEUE_URL"] = QUEUE_URL

    def tearDown(self):
        handler._sqs = None
        os.environ.pop("QUEUE_URL", None)

    def test_decodes_a_subscription_payload_and_sends_the_contract_fields_only(self):
        result = handler.handler(subscription(activity()), None)

        self.assertEqual({"forwarded": 1, "skipped": 0}, result)
        queue_url, body, _ = self.sqs.sent[0]
        self.assertEqual(QUEUE_URL, queue_url)
        self.assertEqual(
            {
                "eventId": "a1b2c3d4-5678-90ab-cdef-EXAMPLE11111",
                "userName": USER,
                "creationDate": "2024-07-17T17:25:55.000Z",
                "eventResponse": "Fail",
                "challenges": [{"challengeName": "Password", "challengeResponse": "Failure"}],
                "riskDecision": "PASS",
            },
            body,
        )

    def test_never_sends_the_ip_device_or_location(self):
        handler.handler(subscription(activity()), None)

        raw = self.sqs.sent[0][2]
        for value in ("192.0.2.1", "Chrome", "Seattle", "United States", "EXAMPLE22222", "1example23456789"):
            self.assertNotIn(value, raw)

    def test_sends_only_failed_sign_ins(self):
        result = handler.handler(
            subscription(
                activity(eventResponse="Pass"),
                activity(eventType="SignUp", eventResponse="Fail"),
                activity(eventType="ForgotPassword"),
                activity(eventId="second"),
            ),
            None,
        )

        self.assertEqual({"forwarded": 1, "skipped": 3}, result)
        self.assertEqual("second", self.sqs.sent[0][1]["eventId"])

    def test_one_message_per_event(self):
        handler.handler(subscription(activity(eventId="one"), activity(eventId="two")), None)

        self.assertEqual(["one", "two"], [body["eventId"] for _, body, _ in self.sqs.sent])

    def test_control_messages_send_nothing(self):
        result = handler.handler(subscription(activity(), message_type="CONTROL_MESSAGE"), None)

        self.assertEqual({"forwarded": 0, "skipped": 0}, result)
        self.assertEqual([], self.sqs.sent)

    def test_malformed_and_incomplete_records_are_skipped(self):
        payload = subscription(activity(eventId=None), activity(userName=""), activity())
        decoded = json.loads(gzip.decompress(base64.b64decode(payload["awslogs"]["data"])))
        decoded["logEvents"].append({"id": "x", "timestamp": 1, "message": "not json"})
        decoded["logEvents"].append({"id": "y", "timestamp": 1, "message": json.dumps(["list"])})
        payload["awslogs"]["data"] = base64.b64encode(gzip.compress(json.dumps(decoded).encode())).decode()

        result = handler.handler(payload, None)

        self.assertEqual({"forwarded": 1, "skipped": 4}, result)

    def test_reads_both_challenge_shapes_and_drops_free_text(self):
        result = handler._failed_sign_in(
            {
                "message": json.dumps(
                    activity(
                        challenges=[
                            {"ChallengeName": "Password", "ChallengeResponse": "Success"},
                            "Mfa:Failure",
                            {"challengeName": "Password", "challengeResponse": "wrong password for 192.0.2.1"},
                            42,
                        ]
                    )
                )
            }
        )

        self.assertEqual(
            [
                {"challengeName": "Password", "challengeResponse": "Success"},
                {"challengeName": "Mfa", "challengeResponse": "Failure"},
            ],
            result["challenges"],
        )

    def test_risk_decision_is_kept_only_as_a_code(self):
        block = handler._failed_sign_in({"message": json.dumps(activity(riskDecision="Block"))})
        free_text = handler._failed_sign_in({"message": json.dumps(activity(riskDecision="blocked from 192.0.2.1"))})

        self.assertEqual("Block", block["riskDecision"])
        self.assertIsNone(free_text["riskDecision"])

    def test_falls_back_to_the_event_timestamp_when_creation_date_is_unreadable(self):
        result = handler._failed_sign_in({"message": json.dumps(activity(creationDate="soon"))})

        self.assertEqual("2024-07-17T17:25:55.677Z", result["creationDate"])

    def test_accepts_an_iso_creation_date(self):
        result = handler._failed_sign_in(
            {"message": json.dumps(activity(creationDate="2024-07-17T10:25:55.139000-07:00"))}
        )

        self.assertEqual("2024-07-17T17:25:55.139Z", result["creationDate"])

    def test_a_failed_send_raises_so_lambda_retries(self):
        handler._sqs = FakeSqs(fail=True)

        with self.assertRaises(RuntimeError):
            handler.handler(subscription(activity()), None)


if __name__ == "__main__":
    unittest.main()

import base64
import datetime as dt
import hashlib
import io
import json
import os
import unittest
from pathlib import Path
from urllib.parse import parse_qs, urlparse

FIXTURES = Path(__file__).resolve().parents[3] / "services/client-management/demo/transaction-scenarios"
os.environ.setdefault("AWS_REGION", "ap-southeast-1")
os.environ.setdefault("BANK_FILES_BUCKET", "crm-dev-123456789012-bank-files")
os.environ["ROSTER_KEY"] = "roster/core-banking-roster.json"
os.environ["CRM_URL"] = "https://crm.example.test/"
os.environ["SCENARIO_DIR"] = str(FIXTURES)

from bank_upload import handler  # noqa: E402

SHA = base64.b64encode(hashlib.sha256(b"x").digest()).decode()
CLIENT = "cd61d56b-2e13-52b3-bff8-748d996431f8"
ACCOUNT = "0005ce01-55b4-531b-9bd1-2a02c9a0afa2"
ROSTER = {"legalEntityId": "sg", "accounts": [{"clientId": CLIENT, "accountId": ACCOUNT},
                                              {"clientId": "other", "accountId": "other"}]}

try:
    import boto3  # noqa: F401
    HAVE_BOTO3 = True
except ImportError:
    HAVE_BOTO3 = False


class FakeS3:
    def __init__(self, roster=ROSTER):
        self.roster = roster
        self.puts = []
        self.reads = 0

    def get_object(self, Bucket, Key):
        self.reads += 1
        if self.roster is None:
            raise RuntimeError("NoSuchKey")
        return {"Body": io.BytesIO(json.dumps(self.roster).encode())}

    def put_object(self, **kwargs):
        self.puts.append(kwargs)
        return {}

    def generate_presigned_url(self, operation, Params, ExpiresIn):
        self.puts.append({"presign": operation, **Params, "ExpiresIn": ExpiresIn})
        return "https://example.test/signed"


def request(method, path, body=None, encoded=False):
    raw = None if body is None else (body if isinstance(body, str) else json.dumps(body))
    if encoded and raw is not None:
        raw = base64.b64encode(raw.encode()).decode()
    return {"rawPath": path, "requestContext": {"http": {"method": method}}, "body": raw, "isBase64Encoded": encoded}


def call(method, path, body=None, s3=None, encoded=False):
    answer = handler.handler(request(method, path, body, encoded), None, s3=s3)
    return answer, (json.loads(answer["body"]) if answer["headers"]["content-type"] == "application/json" else None)


class PageTest(unittest.TestCase):
    def test_serves_the_page_with_a_strict_policy(self):
        answer, _ = call("GET", "/")
        self.assertEqual(answer["statusCode"], 200)
        self.assertIn("Send a transaction file", answer["body"])
        self.assertNotIn("access code", answer["body"].lower())
        csp = answer["headers"]["content-security-policy"]
        self.assertIn("script-src 'self'", csp)
        self.assertIn("connect-src 'self' https://crm-dev-123456789012-bank-files.s3.ap-southeast-1.amazonaws.com", csp)
        self.assertIn("frame-ancestors 'none'", csp)

    def test_serves_the_script(self):
        answer, _ = call("GET", "/page.js")
        self.assertIn("/send-scenario", answer["body"])

    def test_anything_else_is_not_found(self):
        self.assertEqual(call("GET", "/inbound/")[0]["statusCode"], 404)
        self.assertEqual(call("GET", "/send-scenario")[0]["statusCode"], 405)
        self.assertEqual(call("POST", "/upload-link", "x" * 3000)[0]["statusCode"], 400)
        self.assertEqual(call("POST", "/send-scenario", "[1]")[0]["statusCode"], 400)


class ScenarioTest(unittest.TestCase):
    def setUp(self):
        handler._roster.update(at=0.0, account=None)

    def test_every_scenario_file_is_a_repository_fixture(self):
        _, scenarios = call("GET", "/scenarios")
        self.assertEqual(len(scenarios), len(handler.SCENARIOS))
        for scenario in scenarios:
            for name in scenario["files"]:
                self.assertTrue((FIXTURES / name).exists(), name)

    def test_a_scenario_is_written_for_a_demo_account_with_fresh_ids(self):
        s3 = FakeS3()
        answer, body = call("POST", "/send-scenario", {"scenario": "partly"}, s3=s3)
        self.assertEqual(answer["statusCode"], 200)
        (put,) = s3.puts
        self.assertRegex(put["Key"], r"^inbound/upload_\d{4}-\d{2}-\d{2}T\d{6}_[0-9a-f]{8}_02-partially-successful\.csv$")
        self.assertEqual((put["IfNoneMatch"], put["ChecksumAlgorithm"], put["ContentType"]), ("*", "SHA256", "text/csv"))
        text = put["Body"].decode()
        self.assertNotIn("11111111-1111-4111-8111-111111111111", text)
        self.assertNotIn("SG-TEST-ENTITY", text)
        self.assertNotIn("DUMMY-", text)
        self.assertIn(f",{CLIENT},{ACCOUNT},sg,", text)
        self.assertIn("not-a-uuid", text)  # Line 8 still has its malformed client ID, so it is still rejected.
        lines = text.splitlines()
        original = (FIXTURES / "02-partially-successful.csv").read_text().splitlines()
        self.assertEqual(len(lines), len(original))
        self.assertEqual(lines[0], original[0])
        self.assertEqual(lines[-1], original[-1])
        self.assertEqual(body["clientUrl"], f"https://crm.example.test/app/clients/{CLIENT}?tab=transactions")
        self.assertEqual(body["keys"], [put["Key"]])

    def test_two_sends_never_collide(self):
        s3 = FakeS3()
        call("POST", "/send-scenario", {"scenario": "successful"}, s3=s3)
        call("POST", "/send-scenario", {"scenario": "successful"}, s3=s3)
        first, second = s3.puts
        self.assertNotEqual(first["Key"], second["Key"])
        self.assertNotEqual(first["Body"], second["Body"])  # Fresh transaction IDs, so not a duplicate file.

    def test_two_file_scenarios_go_in_import_order_with_shared_ids(self):
        s3 = FakeS3()
        call("POST", "/send-scenario", {"scenario": "status-change"}, s3=s3)
        pending, change = s3.puts
        self.assertLess(pending["Key"], change["Key"])
        ids = lambda put: {line.split(",")[0] for line in put["Body"].decode().splitlines()[1:-1]}
        self.assertEqual(ids(pending), ids(change))

    def test_the_duplicate_scenario_sends_the_same_bytes_twice(self):
        s3 = FakeS3()
        call("POST", "/send-scenario", {"scenario": "duplicate"}, s3=s3)
        first, again = s3.puts
        self.assertLess(first["Key"], again["Key"])
        self.assertEqual(first["Body"], again["Body"])

    def test_broken_formats_are_sent_byte_for_byte(self):
        for scenario, name in (("xlsx", "06b-unsupported-format.xlsx"), ("xlsx-named-csv", "06c-xlsx-named.csv"),
                               ("zero-bytes", "07b-zero-bytes.csv"), ("xml", "06-unsupported-format.xml")):
            s3 = FakeS3()
            call("POST", "/send-scenario", {"scenario": scenario}, s3=s3)
            (put,) = s3.puts
            self.assertEqual(put["Body"], (FIXTURES / name).read_bytes(), scenario)
            self.assertTrue(put["Key"].endswith("_" + name))

    def test_corrupted_encoding_keeps_its_bad_bytes(self):
        s3 = FakeS3()
        call("POST", "/send-scenario", {"scenario": "bad-encoding"}, s3=s3)
        (put,) = s3.puts
        with self.assertRaises(UnicodeDecodeError):
            put["Body"].decode("utf-8")
        self.assertIn(CLIENT.encode(), put["Body"])

    def test_the_roster_is_read_once_in_a_while(self):
        s3 = FakeS3()
        for _ in range(3):
            call("POST", "/send-scenario", {"scenario": "empty"}, s3=s3)
        self.assertEqual(s3.reads, 1)

    def test_no_roster_sends_nothing(self):
        s3 = FakeS3(roster=None)
        answer, body = call("POST", "/send-scenario", {"scenario": "successful"}, s3=s3)
        self.assertEqual(answer["statusCode"], 503)
        self.assertEqual(s3.puts, [])
        answer, _ = call("POST", "/send-scenario", {"scenario": "successful"}, s3=FakeS3({"legalEntityId": "sg", "accounts": []}))
        self.assertEqual(answer["statusCode"], 503)

    def test_an_unknown_scenario_is_refused(self):
        s3 = FakeS3()
        for scenario in ("nope", None, 3, "../../etc/passwd"):
            answer, _ = call("POST", "/send-scenario", {"scenario": scenario}, s3=s3)
            self.assertEqual(answer["statusCode"], 400)
        self.assertEqual(s3.puts, [])


class ScenarioFileTest(unittest.TestCase):
    def setUp(self):
        handler._roster.update(at=0.0, account=None)

    def get(self, query):
        event = {"rawPath": "/scenario-file", "queryStringParameters": query, "requestContext": {"http": {"method": "GET"}}}
        return handler.handler(event, None, s3=FakeS3())

    def test_a_scenario_file_is_shown_as_the_bank_would_send_it(self):
        answer = self.get({"scenario": "successful", "file": "01-successful.csv"})
        self.assertEqual(answer["statusCode"], 200)
        self.assertTrue(answer["isBase64Encoded"])
        text = base64.b64decode(answer["body"]).decode()
        self.assertIn(f",{CLIENT},{ACCOUNT},sg,", text)
        self.assertNotIn("DUMMY-", text)
        self.assertEqual(answer["headers"]["content-type"], "text/csv")
        self.assertEqual(answer["headers"]["content-disposition"], 'inline; filename="01-successful.csv"')
        self.assertIn("sandbox", answer["headers"]["content-security-policy"])

    def test_download_and_raw_files(self):
        answer = self.get({"scenario": "xlsx", "file": "06b-unsupported-format.xlsx", "download": "1"})
        self.assertEqual(base64.b64decode(answer["body"]), (FIXTURES / "06b-unsupported-format.xlsx").read_bytes())
        self.assertEqual(answer["headers"]["content-disposition"], 'attachment; filename="06b-unsupported-format.xlsx"')
        answer = self.get({"scenario": "zero-bytes", "file": "07b-zero-bytes.csv"})
        self.assertEqual(base64.b64decode(answer["body"]), b"")

    def test_only_a_scenario_s_own_files(self):
        for query in ({"scenario": "successful", "file": "02-partially-successful.csv"},
                      {"scenario": "successful", "file": "../handler.py"}, {"scenario": "nope", "file": "01-successful.csv"},
                      {}, None):
            self.assertEqual(self.get(query)["statusCode"], 404, query)


class UploadLinkTest(unittest.TestCase):
    def test_size_must_be_one_byte_to_one_megabyte(self):
        for size in (0, -1, handler.MAX_BYTES + 1, "10", True, 1.5, None):
            s3 = FakeS3()
            answer, _ = call("POST", "/upload-link", {"size": size, "sha256": SHA}, s3=s3)
            self.assertEqual(answer["statusCode"], 400, size)
            self.assertEqual(s3.puts, [])

    def test_checksum_must_be_a_base64_sha256(self):
        for sha in (None, "", "not base64!", base64.b64encode(b"short").decode()):
            answer, _ = call("POST", "/upload-link", {"size": 10, "sha256": sha}, s3=FakeS3())
            self.assertEqual(answer["statusCode"], 400, sha)

    def test_signs_one_new_object_in_inbound_with_its_size_and_checksum(self):
        s3 = FakeS3()
        answer, body = call("POST", "/upload-link", {"size": 1234, "sha256": SHA}, s3=s3, encoded=True)
        self.assertEqual(answer["statusCode"], 200)
        (params,) = s3.puts
        self.assertEqual((params["presign"], params["ExpiresIn"]), ("put_object", 300))
        self.assertRegex(params["Key"], r"^inbound/upload_\d{4}-\d{2}-\d{2}T\d{6}_[0-9a-f]{8}\.csv$")
        self.assertEqual((params["ContentLength"], params["ChecksumSHA256"], params["IfNoneMatch"]), (1234, SHA, "*"))
        self.assertEqual(body["headers"], {"Content-Type": "text/csv", "x-amz-checksum-sha256": SHA, "If-None-Match": "*"})

    def test_keys_are_unique_and_sort_by_time(self):
        now = dt.datetime(2026, 11, 6, 14, 5, 9, tzinfo=dt.timezone.utc)
        keys = {handler.key_prefix(now)[0] for _ in range(50)}
        self.assertEqual(len(keys), 50)
        self.assertTrue(all(k.startswith("inbound/upload_2026-11-06T140509_") for k in keys))


@unittest.skipUnless(HAVE_BOTO3, "boto3 is not installed")
class RealSignatureTest(unittest.TestCase):
    def setUp(self):
        os.environ.update(AWS_ACCESS_KEY_ID="AKIAEXAMPLE", AWS_SECRET_ACCESS_KEY="secret", AWS_SESSION_TOKEN="token")
        handler._s3 = None

    def test_the_size_checksum_and_only_if_absent_are_signed(self):
        _, body = call("POST", "/upload-link", {"size": 99, "sha256": SHA})
        url = urlparse(body["url"])
        self.assertEqual(url.netloc, "crm-dev-123456789012-bank-files.s3.ap-southeast-1.amazonaws.com")
        query = parse_qs(url.query)
        signed = query["X-Amz-SignedHeaders"][0].split(";")
        for header in ("content-length", "content-type", "host", "if-none-match", "x-amz-checksum-sha256"):
            self.assertIn(header, signed)
        self.assertEqual(query["X-Amz-Expires"], ["300"])
        self.assertNotIn("x-amz-sdk-checksum-algorithm", {k.lower() for k in query})


if __name__ == "__main__":
    unittest.main()

"""The synthetic bank's upload page: a demo stand-in for how core banking hands over a transaction file.

A Lambda function URL serves one page and three endpoints:

- GET /scenarios lists the ready-made files: the repository's import scenarios
  (services/client-management/demo/transaction-scenarios), packaged with the function, and
  GET /scenario-file?scenario=&file=[&download=1] returns one as the bank would send it.
- POST /send-scenario puts one scenario into the bank-files bucket's inbound/. The fixtures are written for
  a local test client, so the bank swaps in one of its own demo accounts (from the roster the seed publishes)
  and gives every transaction a fresh ID, so each scenario shows its intended outcome on dev and a second
  send is not mistaken for a duplicate. A two-file scenario (a status change, a duplicate) is sent as two
  files, in the order they must import.
- POST /upload-link hands out a 5-minute presigned PUT for a person's own CSV, for one new object named
  here, with its size, SHA-256 and "only if absent" signed in; the browser puts the file straight into
  inbound/.

Every file lands as inbound/upload_<UTC time>_<random>[_<fixture>], and is created only if absent. The
function reaches S3 only through the bank network's S3 gateway endpoint. The log holds outcomes and object
names only, never file contents.
"""
from __future__ import annotations

import base64
import binascii
import datetime as dt
import json
import logging
import os
import secrets
import time
from pathlib import Path

LOG = logging.getLogger()
LOG.setLevel(logging.INFO)

MAX_BYTES = 1_048_576
LINK_SECONDS = 300
ROSTER_SECONDS = 300
HERE = Path(__file__).parent
PAGE = (HERE / "page.html").read_text(encoding="utf-8")
SCRIPT = (HERE / "page.js").read_text(encoding="utf-8")

# The fixtures' local test client, account and legal entity (manifest.json), and their ID prefix.
FIXTURE_CLIENT = b"11111111-1111-4111-8111-111111111111"
FIXTURE_ACCOUNT = b"22222222-2222-4222-8222-222222222222"
FIXTURE_ENTITY = b"SG-TEST-ENTITY"
FIXTURE_PREFIX = b"DUMMY-"

# What each scenario sends and what the import should make of it (manifest.json and transaction-scenarios.md).
# Files marked raw are sent byte for byte: they fail on their format, and rewriting a spreadsheet would break it.
SCENARIOS = [
    {"id": "successful", "title": "Successful file", "files": ["01-successful.csv"],
     "expect": "Succeeded: 12 transactions imported, every type and status."},
    {"id": "partly", "title": "Partly successful", "files": ["02-partially-successful.csv"],
     "expect": "Partially successful: 2 imported, 7 rejected, each with its line, column and reason."},
    {"id": "all-rejected", "title": "Every row rejected", "files": ["03-all-records-rejected.csv"],
     "expect": "Failed: 6 rows, all rejected; nothing imported."},
    {"id": "truncated", "title": "Truncated file", "files": ["04-truncated.csv"],
     "expect": "Failed: the trailer says 12 rows, the file has 7 (RECORD_COUNT_MISMATCH)."},
    {"id": "no-trailer", "title": "Missing trailer", "files": ["04b-no-trailer.csv"],
     "expect": "Failed: no TRAILER line (MISSING_TRAILER)."},
    {"id": "bad-encoding", "title": "Corrupted encoding", "files": ["05-corrupted-encoding.csv"],
     "expect": "Failed: line 5 is not UTF-8 (INVALID_ENCODING)."},
    {"id": "xml", "title": "XML instead of CSV", "files": ["06-unsupported-format.xml"], "raw": True,
     "expect": "Failed: unsupported format, XML."},
    {"id": "xlsx", "title": "Excel spreadsheet", "files": ["06b-unsupported-format.xlsx"], "raw": True,
     "expect": "Failed: unsupported format, XLSX."},
    {"id": "xlsx-named-csv", "title": "Spreadsheet renamed .csv", "files": ["06c-xlsx-named.csv"], "raw": True,
     "expect": "Failed: still a spreadsheet inside (UNSUPPORTED_FORMAT, XLSX)."},
    {"id": "empty", "title": "Empty file", "files": ["07-empty.csv"],
     "expect": "Succeeded with nothing to import: a header and TRAILER,0."},
    {"id": "zero-bytes", "title": "Zero-byte file", "files": ["07b-zero-bytes.csv"], "raw": True,
     "expect": "Failed: the file is empty (EMPTY_FILE)."},
    {"id": "wrong-header", "title": "Wrong header", "files": ["10-wrong-header.csv"],
     "expect": "Failed: line 1 is not the expected header (INVALID_HEADER)."},
    {"id": "status-change", "title": "Status change", "files": ["08a-status-change-pending.csv", "08b-status-change.csv"],
     "expect": "Two files: two pending transactions, then the bank corrects them to completed and failed. "
               "Both succeed; the same 2 transactions are updated, not duplicated."},
    {"id": "duplicate", "title": "Same file twice", "files": ["01-successful.csv", "11-duplicate.csv"],
     "expect": "Two identical files: the first succeeds, the second is skipped (DUPLICATE_FILE)."},
]
BY_ID = {scenario["id"]: scenario for scenario in SCENARIOS}

_s3 = None
_roster = {"at": 0.0, "account": None}


def _client():
    global _s3
    if _s3 is None:
        import boto3
        from botocore.config import Config

        _s3 = boto3.client(
            "s3",
            region_name=os.environ["AWS_REGION"],
            config=Config(signature_version="s3v4", s3={"addressing_style": "virtual"},
                          request_checksum_calculation="when_required", connect_timeout=3, read_timeout=5,
                          retries={"max_attempts": 2}),
        )
    return _s3


def bucket_origin(bucket: str, region: str) -> str:
    return f"https://{bucket}.s3.{region}.amazonaws.com"


def _headers(content_type: str, **extra) -> dict:
    return {"content-type": content_type, "cache-control": "no-store", "x-content-type-options": "nosniff",
            "referrer-policy": "no-referrer", **extra}


def _json(status: int, body) -> dict:
    return {"statusCode": status, "headers": _headers("application/json"), "body": json.dumps(body)}


def page() -> dict:
    csp = ("default-src 'none'; script-src 'self'; style-src 'unsafe-inline'; "
           f"connect-src 'self' {bucket_origin(os.environ['BANK_FILES_BUCKET'], os.environ['AWS_REGION'])}; "
           "form-action 'none'; frame-ancestors 'none'; base-uri 'none'")
    return {"statusCode": 200, "headers": _headers("text/html; charset=utf-8", **{"content-security-policy": csp}),
            "body": PAGE}


def script() -> dict:
    return {"statusCode": 200, "headers": _headers("text/javascript; charset=utf-8"), "body": SCRIPT}


def scenario_list() -> dict:
    return _json(200, [{"id": s["id"], "title": s["title"], "expect": s["expect"], "files": s["files"]}
                       for s in SCENARIOS])


def fixture(name: str) -> bytes:
    """A packaged fixture. In the function package each is base64 (scenarios/<name>.b64), since Terraform
    can only package text; tests point SCENARIO_DIR at the repository's fixtures as they are."""
    folder = Path(os.environ.get("SCENARIO_DIR", HERE.parent / "scenarios"))
    packaged = folder / f"{name}.b64"
    if packaged.exists():
        return base64.b64decode(packaged.read_text(encoding="ascii"))
    return (folder / name).read_bytes()


def demo_account(s3) -> dict:
    """The demo account scenarios are written for: the roster's first, read at most every 5 minutes."""
    if _roster["account"] is None or time.monotonic() - _roster["at"] > ROSTER_SECONDS:
        body = s3.get_object(Bucket=os.environ["BANK_FILES_BUCKET"], Key=os.environ["ROSTER_KEY"])["Body"].read()
        document = json.loads(body)
        accounts = document.get("accounts") or []
        if not accounts:
            raise LookupError("the roster has no accounts")
        _roster.update(at=time.monotonic(), account={"legalEntityId": document["legalEntityId"], **accounts[0]})
    return _roster["account"]


def rewrite(content: bytes, account: dict, batch: str) -> bytes:
    return (content.replace(FIXTURE_CLIENT, account["clientId"].encode())
            .replace(FIXTURE_ACCOUNT, account["accountId"].encode())
            .replace(FIXTURE_ENTITY, account["legalEntityId"].encode())
            .replace(FIXTURE_PREFIX, f"BANK-{batch}-".encode()))


def key_prefix(now: dt.datetime) -> tuple[str, str]:
    batch = secrets.token_hex(4)
    return f"inbound/upload_{now.strftime('%Y-%m-%dT%H%M%S')}_{batch}", batch


def send_scenario(body: dict, s3=None, now: dt.datetime | None = None) -> dict:
    scenario = BY_ID.get(body.get("scenario"))
    if scenario is None:
        return _json(400, {"error": "Choose one of the scenarios."})
    s3 = s3 or _client()
    try:
        account = demo_account(s3)
    except Exception as error:  # The seed has not published the roster yet, or S3 is unreachable.
        LOG.warning(json.dumps({"outcome": "no-roster", "error": type(error).__name__}))
        return _json(503, {"error": "The bank has no demo accounts yet. Try again once dev has finished starting."})
    prefix, batch = key_prefix(now or dt.datetime.now(dt.timezone.utc))
    keys = []
    for name in scenario["files"]:
        content = fixture(name)
        if not scenario.get("raw"):
            content = rewrite(content, account, batch)
        key = f"{prefix}_{name}"
        s3.put_object(Bucket=os.environ["BANK_FILES_BUCKET"], Key=key, Body=content, IfNoneMatch="*",
                      ContentType="text/csv" if name.endswith(".csv") else "application/octet-stream",
                      ChecksumAlgorithm="SHA256")
        keys.append(key)
    LOG.info(json.dumps({"outcome": "scenario", "scenario": scenario["id"], "keys": keys}))
    site = os.environ.get("CRM_URL", "").rstrip("/")
    return _json(200, {"keys": keys, "clientId": account["clientId"], "expect": scenario["expect"],
                       "clientUrl": f"{site}/app/clients/{account['clientId']}?tab=transactions" if site else None})


def scenario_file(query: dict, s3=None) -> dict:
    """One scenario file as the bank would send it, to view or download (?download=1). It is written for
    the same demo account, with its own fresh IDs, so a downloaded file can also be sent as your own."""
    scenario = BY_ID.get(query.get("scenario"))
    name = query.get("file")
    if scenario is None or name not in scenario["files"]:
        return _json(404, {"error": "No such scenario file."})
    content = fixture(name)
    if not scenario.get("raw"):
        try:
            account = demo_account(s3 or _client())
        except Exception as error:
            LOG.warning(json.dumps({"outcome": "no-roster", "error": type(error).__name__}))
            return _json(503, {"error": "The bank has no demo accounts yet."})
        content = rewrite(content, account, secrets.token_hex(4))
    kind = ("text/csv" if name.endswith(".csv") else "application/xml" if name.endswith(".xml")
            else "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    disposition = "attachment" if query.get("download") == "1" else "inline"
    return {"statusCode": 200, "isBase64Encoded": True, "body": base64.b64encode(content).decode("ascii"),
            "headers": _headers(kind, **{"content-disposition": f'{disposition}; filename="{name}"',
                                         "content-security-policy": "default-src 'none'; sandbox"})}


def checksum(value: object) -> str | None:
    """The file's SHA-256 as S3 takes it: base64 of the 32 bytes."""
    if not isinstance(value, str):
        return None
    try:
        raw = base64.b64decode(value, validate=True)
    except (binascii.Error, ValueError):
        return None
    return value if len(raw) == 32 else None


def upload_link(body: dict, s3=None, now: dt.datetime | None = None) -> dict:
    size = body.get("size")
    if not isinstance(size, int) or isinstance(size, bool) or not 0 < size <= MAX_BYTES:
        return _json(400, {"error": f"Choose a CSV file of at most {MAX_BYTES // 1024} KB."})
    sha256 = checksum(body.get("sha256"))
    if sha256 is None:
        return _json(400, {"error": "The file's SHA-256 is missing."})
    prefix, _ = key_prefix(now or dt.datetime.now(dt.timezone.utc))
    key = f"{prefix}.csv"
    url = (s3 or _client()).generate_presigned_url(
        "put_object",
        Params={"Bucket": os.environ["BANK_FILES_BUCKET"], "Key": key, "ContentType": "text/csv",
                "ContentLength": size, "ChecksumSHA256": sha256, "IfNoneMatch": "*"},
        ExpiresIn=LINK_SECONDS,
    )
    LOG.info(json.dumps({"outcome": "link", "key": key, "bytes": size}))
    return _json(200, {"url": url, "key": key, "expiresInSeconds": LINK_SECONDS,
                       "headers": {"Content-Type": "text/csv", "x-amz-checksum-sha256": sha256,
                                   "If-None-Match": "*"}})


def _body(event) -> dict | None:
    raw = event.get("body") or ""
    if event.get("isBase64Encoded"):
        raw = base64.b64decode(raw).decode("utf-8", "replace")
    if len(raw) > 2048:
        return None
    try:
        body = json.loads(raw)
    except ValueError:
        return None
    return body if isinstance(body, dict) else None


def handler(event, context, s3=None):
    http = event.get("requestContext", {}).get("http", {})
    method, path = http.get("method", ""), event.get("rawPath", "/")
    routes = {("GET", "/"): page, ("GET", "/page.js"): script, ("GET", "/scenarios"): scenario_list}
    if (method, path) in routes:
        return routes[(method, path)]()
    if (method, path) == ("GET", "/scenario-file"):
        return scenario_file(event.get("queryStringParameters") or {}, s3=s3)
    actions = {"/send-scenario": send_scenario, "/upload-link": upload_link}
    if path in actions:
        if method != "POST":
            return _json(405, {"error": "Use POST."})
        body = _body(event)
        if body is None:
            return _json(400, {"error": "Send a small JSON body."})
        return actions[path](body, s3=s3)
    return _json(404, {"error": "Not found."})

"""Forward Cognito failed sign-ins from the user-activity log to User Management's queue.

A CloudWatch Logs subscription filter invokes this with a gzip + base64 payload of Cognito
threat-protection user-activity records. Each failed ``SignIn`` becomes one SQS message holding
only ``eventId``, ``userName``, ``creationDate``, ``eventResponse``, ``challenges`` and
``riskDecision``. IP address, device, location and every other field stay in the log group.
"""

from __future__ import annotations

import base64
import gzip
import json
import logging
import os
import re
from datetime import datetime, timezone
from typing import Any

LOGGER = logging.getLogger(__name__)
LOGGER.setLevel(logging.INFO)

# Cognito's own vocabulary is short CamelCase or UPPER_CASE words. Anything else is dropped rather
# than forwarded, so free text can never reach the audit.
TOKEN = re.compile(r"^[A-Za-z][A-Za-z_]{0,39}$")
MAX_TEXT = 128
# Cognito writes creationDate like Java's Date.toString(): "Wed Jul 17 17:25:55 UTC 2024".
CREATION_DATE_FORMAT = "%a %b %d %H:%M:%S %Y"

_sqs: Any | None = None


def _client() -> Any:
    global _sqs
    if _sqs is None:
        import boto3

        _sqs = boto3.client("sqs")
    return _sqs


def handler(event: dict[str, Any], context: Any) -> dict[str, int]:
    """Send one message per failed sign-in. Raises if a send fails, so Lambda retries the batch."""
    payload = _decode(event)
    if payload.get("messageType") != "DATA_MESSAGE":
        return {"forwarded": 0, "skipped": 0}

    queue_url = os.environ["QUEUE_URL"]
    forwarded = 0
    skipped = 0
    for log_event in payload.get("logEvents", []):
        message = _failed_sign_in(log_event)
        if message is None:
            skipped += 1
            continue
        # The SQS message ID is not needed: User Management keys idempotency on eventId.
        _client().send_message(QueueUrl=queue_url, MessageBody=json.dumps(message, separators=(",", ":")))
        forwarded += 1
    LOGGER.info("Sign-in events forwarded=%d skipped=%d", forwarded, skipped)
    return {"forwarded": forwarded, "skipped": skipped}


def _decode(event: dict[str, Any]) -> dict[str, Any]:
    data = event["awslogs"]["data"]
    return json.loads(gzip.decompress(base64.b64decode(data)))


def _failed_sign_in(log_event: dict[str, Any]) -> dict[str, Any] | None:
    """The safe subset of one failed sign-in, or None for anything else or anything malformed."""
    try:
        record = json.loads(log_event["message"])
    except (KeyError, TypeError, ValueError):
        return None
    if not isinstance(record, dict):
        return None
    message = record.get("message")
    if not isinstance(message, dict):
        return None
    if message.get("eventType") != "SignIn" or message.get("eventResponse") != "Fail":
        return None

    event_id = _text(message.get("eventId"))
    user_name = _text(message.get("userName"))
    if event_id is None or user_name is None:
        return None
    creation_date = _instant(message.get("creationDate"), record.get("eventTimestamp"), log_event.get("timestamp"))
    if creation_date is None:
        return None

    risk = message.get("riskDecision")
    return {
        "eventId": event_id,
        "userName": user_name,
        "creationDate": creation_date,
        "eventResponse": "Fail",
        "challenges": _challenges(message.get("challenges")),
        "riskDecision": risk if isinstance(risk, str) and TOKEN.fullmatch(risk) else None,
    }


def _text(value: Any) -> str | None:
    if not isinstance(value, str):
        return None
    value = value.strip()
    return value if 0 < len(value) <= MAX_TEXT else None


def _challenges(value: Any) -> list[dict[str, str]]:
    """Name and result of each challenge, as {"challengeName", "challengeResponse"} pairs.

    AWS documents the field without an element schema, so both the API's object form
    (ChallengeName/ChallengeResponse, any letter case) and a "Name:Response" string are read.
    """
    if not isinstance(value, list):
        return []
    challenges = []
    for item in value:
        name = response = None
        if isinstance(item, dict):
            lowered = {str(key).lower(): entry for key, entry in item.items()}
            name, response = lowered.get("challengename"), lowered.get("challengeresponse")
        elif isinstance(item, str) and ":" in item:
            name, response = (part.strip() for part in item.split(":", 1))
        if isinstance(name, str) and isinstance(response, str) and TOKEN.fullmatch(name) and TOKEN.fullmatch(response):
            challenges.append({"challengeName": name, "challengeResponse": response})
    return challenges


def _instant(creation_date: Any, event_timestamp: Any, log_timestamp: Any) -> str | None:
    """ISO-8601 UTC, from creationDate, else the record's eventTimestamp, else the log event's."""
    if isinstance(creation_date, str):
        parsed = _parse_creation_date(creation_date.strip())
        if parsed is not None:
            return _iso(parsed)
    for millis in (event_timestamp, log_timestamp):
        try:
            return _iso(datetime.fromtimestamp(int(millis) / 1000, tz=timezone.utc))
        except (TypeError, ValueError, OverflowError, OSError):
            continue
    return None


def _parse_creation_date(value: str) -> datetime | None:
    parts = value.split()
    if len(parts) == 6 and parts[4] in {"UTC", "GMT"}:
        try:
            return datetime.strptime(" ".join(parts[:4] + parts[5:]), CREATION_DATE_FORMAT).replace(tzinfo=timezone.utc)
        except ValueError:
            return None
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        return None
    return parsed.astimezone(timezone.utc) if parsed.tzinfo else None


def _iso(moment: datetime) -> str:
    return moment.astimezone(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")

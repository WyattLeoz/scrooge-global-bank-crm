"""Validate canonical CRM audit events and append them to DynamoDB."""

from __future__ import annotations

import hashlib
import json
import logging
import os
import re
from datetime import datetime, timezone
from typing import Any
from uuid import UUID

LOGGER = logging.getLogger(__name__)
LOGGER.setLevel(logging.INFO)

DETAIL_TYPE = "CRM Audit Event"
SOURCE_SERVICES = {
    "crm.user-management": "USER_MANAGEMENT",
    "crm.client-management": "CLIENT_MANAGEMENT",
    "crm.client-request-case-management": "CLIENT_REQUEST_CASE_MANAGEMENT",
    "crm.engagement-outreach": "ENGAGEMENT_OUTREACH",
    "crm.lake-exporter": "LAKE_EXPORTER",
}
OUTCOMES = {"SUCCEEDED", "DENIED", "FAILED", "PARTIALLY_SUCCESSFUL"}
ACTION = re.compile(r"^[A-Z][A-Z0-9_]{2,79}$")
REASON = re.compile(r"^[A-Z][A-Z0-9_]{1,79}$")
# Where an action came from when that is not the actor alone, such as AI_PROPOSED for a
# case an Agent opened from an AI proposal. Optional, and absent from older events.
ORIGIN = re.compile(r"^[A-Z][A-Z0-9_]{1,39}$")
# Optional facts about an action that are neither identifiers nor personal data, such as the lake's
# data version, the tables a question read and its row counts. Values are whole numbers, true/false,
# or short codes with no spaces, so a sentence (a question's text, a note) cannot be carried.
DETAIL_KEY = re.compile(r"^[a-z][A-Za-z0-9]{0,31}$")
DETAIL_TEXT = re.compile(r"^[A-Za-z0-9_.:+,-]{1,200}$")
MAX_DETAILS = 12
ALLOWED_DETAIL_FIELDS = {
    "schemaVersion",
    "eventId",
    "idempotencyKey",
    "legalEntityId",
    "correlationId",
    "actorId",
    "userId",
    "clientId",
    "accountId",
    "transactionId",
    "caseId",
    "action",
    "outcome",
    "reasonCode",
    "origin",
    "occurredAt",
    "details",
    "contentDigest",
}

_table: Any | None = None


def _audit_table() -> Any:
    global _table
    if _table is None:
        import boto3

        _table = boto3.resource("dynamodb").Table(os.environ["AUDIT_TABLE_NAME"])
    return _table


def handler(event: dict[str, Any], context: Any) -> dict[str, list[dict[str, str]]]:
    """Process an SQS batch without retrying records that were stored successfully."""
    failures: list[dict[str, str]] = []
    for record in event.get("Records", []):
        message_id = record.get("messageId", "missing-message-id")
        try:
            envelope = json.loads(record["body"])
            item = _item_from(envelope)
            _append(item)
        except Exception as error:
            LOGGER.error(
                "Audit event failed messageId=%s errorType=%s",
                message_id,
                type(error).__name__,
            )
            failures.append({"itemIdentifier": message_id})
    return {"batchItemFailures": failures}


def _item_from(envelope: dict[str, Any]) -> dict[str, Any]:
    if envelope.get("detail-type") != DETAIL_TYPE:
        raise ValueError("unsupported detail type")
    source = envelope.get("source")
    source_service = SOURCE_SERVICES.get(source)
    if source_service is None:
        raise ValueError("unsupported audit source")

    detail = envelope.get("detail")
    if not isinstance(detail, dict):
        raise ValueError("detail must be an object")
    unexpected = set(detail) - ALLOWED_DETAIL_FIELDS
    if unexpected:
        raise ValueError("audit detail contains unsupported fields")

    if type(detail.get("schemaVersion")) is not int or detail["schemaVersion"] != 1:
        raise ValueError("unsupported schema version")

    event_id = _uuid(detail, "eventId", required=True)
    user_id = _uuid(detail, "userId")
    client_id = _uuid(detail, "clientId")
    account_id = _uuid(detail, "accountId")
    transaction_id = _uuid(detail, "transactionId")
    case_id = _uuid(detail, "caseId")
    idempotency_key = _text(detail, "idempotencyKey", 128)
    legal_entity_id = _text(detail, "legalEntityId", 64)
    correlation_id = _text(detail, "correlationId", 128)
    actor_id = _text(detail, "actorId", 128)
    action = _text(detail, "action", 80)
    outcome = _text(detail, "outcome", 32)
    reason_code = detail.get("reasonCode")
    origin = detail.get("origin")

    if ACTION.fullmatch(action) is None:
        raise ValueError("invalid audit action")
    if outcome not in OUTCOMES:
        raise ValueError("invalid audit outcome")
    if reason_code is not None and (
        not isinstance(reason_code, str) or REASON.fullmatch(reason_code) is None
    ):
        raise ValueError("invalid reason code")
    if origin is not None and (
        not isinstance(origin, str) or ORIGIN.fullmatch(origin) is None
    ):
        raise ValueError("invalid origin")

    occurred_at = _instant(detail.get("occurredAt"))
    details = _details(detail.get("details"))
    canonical = {
        "schemaVersion": 1,
        "eventId": event_id,
        "idempotencyKey": idempotency_key,
        "sourceService": source_service,
        "legalEntityId": legal_entity_id,
        "correlationId": correlation_id,
        "actorId": actor_id,
        "userId": user_id,
        "clientId": client_id,
        "accountId": account_id,
        "transactionId": transaction_id,
        "caseId": case_id,
        "action": action,
        "outcome": outcome,
        "reasonCode": reason_code,
        "occurredAt": occurred_at,
    }
    # Each optional field joins the digest only when present, so the digest of every event without it is unchanged.
    if origin is not None:
        canonical["origin"] = origin
    if details is not None:
        canonical["details"] = details
    digest = hashlib.sha256(
        json.dumps(canonical, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    ).hexdigest()

    supplied_digest = detail.get("contentDigest")
    if supplied_digest is not None and supplied_digest != digest:
        raise ValueError("content digest does not match safe audit metadata")

    item: dict[str, Any] = {
        "schema_version": 1,
        "event_id": event_id,
        "idempotency_key": idempotency_key,
        "source_service": source_service,
        "legal_entity_id": legal_entity_id,
        "action": action,
        "outcome": outcome,
        "actor_id": actor_id,
        "occurred_at": occurred_at,
        "audit_list_partition": "ALL",
        "audit_list_sort": f"{occurred_at}#{event_id}",
        "correlation_id": correlation_id,
        "payload_kind": "NONE",
        "content_digest": digest,
    }
    optional = {
        "user_id": user_id,
        "client_id": client_id,
        "account_id": account_id,
        "transaction_id": transaction_id,
        "case_id": case_id,
        "reason_code": reason_code,
        "origin": origin,
        "details": details,
    }
    item.update({key: value for key, value in optional.items() if value is not None})

    resource_id = client_id or case_id
    if resource_id is not None:
        item["source_resource_partition"] = (
            f"{legal_entity_id}#{source_service}#{resource_id}"
        )
        item["source_resource_sort"] = f"{occurred_at}#{event_id}"
    return item


def _append(item: dict[str, Any]) -> None:
    from boto3.dynamodb.conditions import Attr

    table = _audit_table()
    try:
        table.put_item(
            Item=item,
            ConditionExpression=Attr("event_id").not_exists(),
        )
    except table.meta.client.exceptions.ConditionalCheckFailedException:
        existing = table.get_item(
            Key={"event_id": item["event_id"]},
            ConsistentRead=True,
        ).get("Item")
        if existing is not None:
            if existing.get("content_digest") == item["content_digest"]:
                return
            # A retry may cross the rollout from the old direct writer. Preserve
            # that historical record when its safe metadata is identical, even
            # though its old digest also covered an encrypted/sanitized payload.
            if existing.get("payload_kind") in {"ENCRYPTED", "SANITIZED"}:
                metadata = set(item) - {"content_digest", "payload_kind"}
                if all(existing.get(key) == item[key] for key in metadata):
                    return
        raise ValueError("event ID already contains different audit content")


def _details(value: Any) -> dict[str, Any] | None:
    if value is None:
        return None
    if not isinstance(value, dict) or not value or len(value) > MAX_DETAILS:
        raise ValueError("details must be an object of 1 to 12 entries")
    for key, item in value.items():
        if not isinstance(key, str) or DETAIL_KEY.fullmatch(key) is None:
            raise ValueError("invalid details key")
        if isinstance(item, bool):
            continue
        if isinstance(item, int):
            if not 0 <= item <= 10**15:
                raise ValueError("details numbers are whole and not negative")
            continue
        if not isinstance(item, str) or DETAIL_TEXT.fullmatch(item) is None:
            raise ValueError("details values are numbers, true/false or short codes")
    return dict(value)


def _uuid(detail: dict[str, Any], field: str, required: bool = False) -> str | None:
    value = detail.get(field)
    if value is None and not required:
        return None
    if not isinstance(value, str):
        raise ValueError(f"{field} must be a UUID")
    return str(UUID(value))


def _text(detail: dict[str, Any], field: str, maximum: int) -> str:
    value = detail.get(field)
    if not isinstance(value, str) or not value.strip() or len(value) > maximum:
        raise ValueError(f"invalid {field}")
    return value


def _instant(value: Any) -> str:
    if not isinstance(value, str):
        raise ValueError("occurredAt must be an ISO-8601 instant")
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError as error:
        raise ValueError("occurredAt must be an ISO-8601 instant") from error
    if parsed.tzinfo is None:
        raise ValueError("occurredAt must include a timezone")
    utc = parsed.astimezone(timezone.utc)
    fraction = re.search(r"T\d{2}:\d{2}:\d{2}\.(\d{1,9})(?:Z|[+-]\d{2}:\d{2})$", value)
    nanos = fraction.group(1).ljust(9, "0") if fraction else "000000000"
    return utc.strftime("%Y-%m-%dT%H:%M:%S.") + nanos + "Z"

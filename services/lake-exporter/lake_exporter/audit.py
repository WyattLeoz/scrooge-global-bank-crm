"""The lake's actions in the CRM's central audit log: who asked, rated, saved or triaged an answer, and each export.

Events go to the CRM's EventBridge bus as source crm.lake-exporter, detail type "CRM Audit Event", and from there
through the same queue and Lambda as every service's into the audit table User Management reads. They carry
identifiers, codes and counts only, never a question, an answer, SQL or a note: `details` values are numbers,
true/false or codes without spaces, which the ingestion Lambda enforces too.

The agent keeps each event in its state table until EventBridge has taken it, and resends any left over (a copy
that stopped, an EventBridge error), so an answer given is audited even if publishing failed at the time. The
event id stays the same on a resend, and the Lambda takes an identical event twice as once. The exporter, which
has no state table, publishes once at the end of a run, with the SDK's retries.

Without LAKE_AUDIT_EVENT_BUS (local runs, tests) events are logged as one JSON line each and go nowhere else.
"""
import json
import re
import threading
import time
import uuid
from datetime import datetime, timezone

SOURCE = "crm.lake-exporter"
DETAIL_TYPE = "CRM Audit Event"
SYSTEM = "SYSTEM"
KEPT = 7 * 24 * 3600  # how long an event waits in the state table for EventBridge
RESEND_AFTER = 60  # seconds an event is left to its own request before the sweep resends it
CODE = re.compile(r"[^A-Za-z0-9_.:+,-]")


def code(value):
    """A details value with no spaces or punctuation the audit contract refuses, at most 200 characters. A
    timestamp's space becomes the ISO "T"."""
    text = re.sub(r"^(\d{4}-\d\d-\d\d) (?=\d)", r"\1T", str(value).strip())
    return CODE.sub("_", text)[:200] or "_"


def reason(error):
    """An exception's class as a reason code: ValueError -> VALUE_ERROR."""
    return re.sub(r"(?<!^)(?=[A-Z])", "_", type(error).__name__).upper()[:80]


class Audit:
    def __init__(self, env, store=None, put_events=None):
        self.bus = env.get("LAKE_AUDIT_EVENT_BUS", "")
        self.legal_entity = env.get("LAKE_LEGAL_ENTITY_ID", "sg")
        self.store = store
        self.put_events = put_events
        if self.bus and put_events is None:
            import boto3
            from botocore.config import Config

            client = boto3.client("events", region_name=env.get("AWS_REGION", "ap-southeast-1"),
                                  config=Config(retries={"max_attempts": 5, "mode": "standard"}))
            self.put_events = client.put_events
        self.lock = threading.Lock()

    def record(self, action, actor, correlation, outcome="SUCCEEDED", reason_code=None, details=None):
        """Records one action; never raises, so a business step that worked is never failed by its audit."""
        event_id = str(uuid.uuid4())
        detail = {
            "schemaVersion": 1, "eventId": event_id, "idempotencyKey": f"{action.lower()}:{event_id}",
            "legalEntityId": self.legal_entity, "correlationId": str(correlation)[:128], "actorId": str(actor)[:128],
            "action": action, "outcome": outcome,
            "occurredAt": datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z"),
        }
        if reason_code:
            detail["reasonCode"] = reason_code
        if details:
            detail["details"] = {key: value if isinstance(value, (bool, int)) else code(value)
                                 for key, value in details.items() if value is not None}
        if not self.bus:
            print(json.dumps({"event": "lake-audit", **detail}), flush=True)
            return detail
        if self.store is not None:
            try:
                self.store.put("audit", event_id, {"detail": detail, "at": time.time()}, KEPT)
            except Exception as error:  # still try to send it now
                print(f"audit not kept eventId={event_id} {type(error).__name__}", flush=True)
        if self.send([detail]) and self.store is not None:
            try:
                self.store.drop("audit", event_id)
            except Exception as error:  # sent; the sweep resends it, which the Lambda takes as once
                print(f"audit sent but not cleared eventId={event_id} {type(error).__name__}", flush=True)
        return detail

    def send(self, details):
        """True when EventBridge took every event."""
        try:
            response = self.put_events(Entries=[{"Source": SOURCE, "DetailType": DETAIL_TYPE, "EventBusName": self.bus,
                                                 "Detail": json.dumps(detail)} for detail in details])
        except Exception as error:
            print(f"audit not sent eventIds={','.join(d['eventId'] for d in details)} {type(error).__name__}", flush=True)
            return False
        if response.get("FailedEntryCount"):
            print(f"audit not sent eventIds={','.join(d['eventId'] for d in details)} failed={response['FailedEntryCount']}",
                  flush=True)
            return False
        return True

    def resend(self, now=None):
        """Sends the events still waiting in the state table, ten at a time (EventBridge's limit); returns how many
        went. Called every minute by the agent; events younger than a minute are left to their own request."""
        if not self.bus or self.store is None:
            return 0
        now = now or time.time()
        with self.lock:
            waiting = [(key, item["detail"]) for key, item in self.store.items("audit").items()
                       if now - item.get("at", 0) >= RESEND_AFTER]
            sent = 0
            for start in range(0, len(waiting), 10):
                batch = waiting[start:start + 10]
                if self.send([detail for _, detail in batch]):
                    for key, _ in batch:
                        self.store.drop("audit", key)
                    sent += len(batch)
            return sent

    def sweep_forever(self, every=60):
        while True:
            time.sleep(every)
            try:
                self.resend()
            except Exception as error:
                print(f"audit sweep failed {type(error).__name__}", flush=True)

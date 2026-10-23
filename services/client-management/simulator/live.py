"""Live, deterministic transaction feed for the synthetic core-banking source.

Time is cut into fixed slots. Each closed slot yields the same few transactions every time it is read,
so the feed needs no stored state: a restart, a replay or a second instance gives identical pages. The
cursor is "live-<slot>-<offset>" and always points at the next unread change, including on the last
page, because Client Management stores the last page's nextCursor as its checkpoint.
"""

import json
import os
import random
import re
import threading
import time
from datetime import datetime, timezone
from decimal import Decimal

CURSOR = re.compile(r"^live-(\d{1,12})-(\d{1,6})$")


class InvalidCursor(Exception):
    pass


class RosterUnavailable(Exception):
    pass


class Roster:
    """The seeded clients and accounts the feed may emit for, refreshed from a file or a secret."""

    def __init__(self, path=None, secret_id=None, ttl=60, clock=time.monotonic):
        self.path = path
        self.secret_id = secret_id
        self.ttl = ttl
        self.clock = clock
        self.lock = threading.Lock()
        self.loaded_at = None
        self.value = None

    def current(self):
        with self.lock:
            if self.value is None or self.clock() - self.loaded_at >= self.ttl:
                try:
                    self.value = self.read()
                except Exception as error:
                    if self.value is None:
                        raise RosterUnavailable(str(error)) from error
                self.loaded_at = self.clock()
            return self.value

    def read(self):
        if self.secret_id:
            import boto3
            text = boto3.client("secretsmanager").get_secret_value(SecretId=self.secret_id)["SecretString"]
        elif self.path:
            with open(self.path, encoding="utf-8") as handle:
                text = handle.read()
        else:
            raise ValueError("No roster source configured")
        document = json.loads(text)
        accounts = sorted(
            ({"clientId": item["clientId"], "accountId": item["accountId"]} for item in document["accounts"]),
            key=lambda item: item["accountId"])
        return {"legalEntityId": document["legalEntityId"], "accounts": accounts}


def roster_from_environment():
    return Roster(path=os.environ.get("DEMO_ROSTER_FILE"), secret_id=os.environ.get("DEMO_ROSTER_SECRET_ID"))


class LiveFeed:
    def __init__(self, roster, tick_seconds=30, max_catchup_slots=2880, seed="scrooge-demo", clock=time.time):
        self.roster = roster
        self.tick = tick_seconds
        self.max_catchup = max_catchup_slots
        self.seed = seed
        self.clock = clock

    def now_slot(self):
        return int(self.clock() // self.tick)

    def page(self, cursor, limit):
        now_slot = self.now_slot()
        if cursor is None:
            # Start from now: the seeded demo data already covers the past.
            return {"items": [], "nextCursor": f"live-{now_slot}-0", "hasMore": False}
        match = CURSOR.match(cursor)
        if not match:
            raise InvalidCursor(cursor)
        slot, offset = int(match.group(1)), int(match.group(2))
        # Tolerate small clock differences but refuse a cursor from the future.
        if slot > now_slot + 1:
            raise InvalidCursor(cursor)
        if slot < now_slot - self.max_catchup:
            slot, offset = now_slot - self.max_catchup, 0
        roster = self.roster.current()
        items = []
        while slot < now_slot and len(items) < limit:
            events = self.events(slot, roster)
            if offset > len(events):
                raise InvalidCursor(cursor)
            taken = events[offset:offset + limit - len(items)]
            items.extend(taken)
            offset += len(taken)
            if offset >= len(events):
                slot, offset = slot + 1, 0
        return {"items": items, "nextCursor": f"live-{slot}-{offset}", "hasMore": slot < now_slot}

    def events(self, slot, roster):
        accounts = roster["accounts"]
        if not accounts:
            return []
        rng = random.Random(f"{self.seed}:{slot}")
        started = slot * self.tick
        events = []
        for index in range(rng.choice([0, 1, 1, 2])):
            account = accounts[rng.randrange(len(accounts))]
            deposit = rng.random() < 0.2
            amount = Decimal(rng.randint(50, 2000) if deposit else rng.randint(3, 180)) + Decimal(rng.randint(0, 99)) / 100
            occurred = datetime.fromtimestamp(started + rng.randrange(self.tick), timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
            events.append({
                "bankTransactionId": f"SIM-{slot}-{index:02d}",
                "clientId": account["clientId"],
                "accountId": account["accountId"],
                "legalEntityId": roster["legalEntityId"],
                "type": "DEPOSIT" if deposit else "WITHDRAWAL",
                "amount": float(amount),
                "currency": "SGD",
                "occurredAt": occurred,
                "status": "FAILED" if rng.random() < 0.04 else "COMPLETED",
                "sourceUpdatedAt": occurred,
            })
        return events

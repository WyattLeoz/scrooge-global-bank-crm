"""Deterministic transaction feed for the synthetic bank, which files.py writes out as bank files.

Time is cut into fixed slots. Each slot yields the same few transactions every time it is read, so the
feed needs no stored state: a restart, a replay or a second run gives identical records.
"""

import json
import os
import random
import threading
import time
from datetime import datetime, timezone
from decimal import Decimal


class RosterUnavailable(Exception):
    pass


class Roster:
    """The seeded clients and accounts the feed may emit for, refreshed from a file or an S3 object."""

    def __init__(self, path=None, bucket=None, key=None, ttl=60, clock=time.monotonic):
        self.path = path
        self.bucket = bucket
        self.key = key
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
        if self.bucket and self.key:
            import boto3
            s3 = boto3.client("s3", region_name=os.environ.get("AWS_REGION"))
            text = s3.get_object(Bucket=self.bucket, Key=self.key)["Body"].read().decode("utf-8")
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
    # The seed task writes the roster to the bank-files bucket; it can outgrow a secret's 64 KB.
    return Roster(path=os.environ.get("DEMO_ROSTER_FILE"), bucket=os.environ.get("BANK_FILES_BUCKET"),
                  key=os.environ.get("DEMO_ROSTER_KEY"))


class LiveFeed:
    def __init__(self, roster, tick_seconds=30, seed="scrooge-demo"):
        self.roster = roster
        self.tick = tick_seconds
        self.seed = seed

    def events(self, slot, roster):
        """The slot's 0 to 2 transactions, with bankTransactionIds SIM-<slot>-<n>."""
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

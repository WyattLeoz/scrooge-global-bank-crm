#!/usr/bin/env python3
"""Generate the engagement-outreach demo seed.

    python3 seed-tools/generate_seed.py           # (re)writes src/main/resources/seed/outreach-demo.json
    python3 seed-tools/generate_seed.py --check   # exit 1 if the committed file is not what this produces

Run from services/engagement-outreach. Standard library only. Deterministic: a fixed RNG seed
and name-based UUIDs, so the same script always writes the same bytes.

The fixture holds which Agent owns each demo client (demo mode's stand-in for Client Management)
and the outreach history the demo starts from: attempts, closures and callbacks. It holds no
names or other client facts. Times are as of ANCHOR; the Java loader shifts them to today.
"""

from __future__ import annotations

import argparse
import json
import random
import sys
import uuid
from datetime import date, datetime, time, timedelta, timezone
from pathlib import Path

ANCHOR = date(2026, 11, 2)
SGT = timezone(timedelta(hours=8))
OUTPUT = Path("src/main/resources/seed/outreach-demo.json")
RNG = random.Random(4207)
NAMESPACE = uuid.UUID("6f1c2a52-4c2e-4f4e-9b7a-0e5d2c1b0a99")

MAYA = "a1111111-1111-4111-8111-111111111111"
BEN = "b2222222-2222-4222-8222-222222222222"
NADIA = "c3333333-3333-4333-8333-333333333333"
AGENTS = [{"agentId": MAYA, "name": "Maya Lim"}, {"agentId": BEN, "name": "Ben Koh"}]

NOTES = {
    "CONNECTED": ["General check-in, no changes needed.", "Confirmed contact details are current.",
                  "Answered a question about statement dates."],
    "NO_ANSWER": [None, "No answer, will try again."],
    "INTERESTED": ["Asked for information on savings options.", "Wants to compare deposit terms."],
    "NOT_INTERESTED": ["Not interested in new products for now."],
    "CALLBACK_REQUESTED": ["Busy, asked to be called back."],
    "DO_NOT_CONTACT": ["Asked not to be contacted again."],
}


def client_id(n: int) -> str:
    return f"5e1e0000-0000-4000-8000-{n:012d}"


def uid(*parts: object) -> str:
    return str(uuid.uuid5(NAMESPACE, "/".join(str(p) for p in parts)))


def at(days_before: int, hour: int, minute: int = 0) -> datetime:
    """A moment `days_before` days before the anchor day, SGT. Negative means after it."""
    return datetime.combine(ANCHOR - timedelta(days=days_before), time(hour, minute), SGT)


def iso(moment: datetime | None) -> str | None:
    return None if moment is None else moment.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


class Seed:
    def __init__(self) -> None:
        self.clients: list[dict] = []
        self.attempts: list[dict] = []
        self.closures: list[dict] = []
        self.callbacks: list[dict] = []

    def client(self, n: int, owner: str) -> str:
        self.clients.append({"clientId": client_id(n), "owningAgentId": owner})
        return client_id(n)

    def attempt(self, client: str, agent: str, when: datetime, outcome: str, *, channel: str = "PHONE",
                direction: str = "OUTBOUND", purpose: str = "RELATIONSHIP", callback_at: datetime | None = None) -> str:
        attempt_id = uid("attempt", client, iso(when))
        connected = outcome != "NO_ANSWER" and channel == "PHONE"
        self.attempts.append({
            "attemptId": attempt_id, "clientId": client, "agentId": agent, "direction": direction,
            "channel": channel, "purpose": purpose, "outcome": outcome, "occurredAt": iso(when),
            "callbackAt": iso(callback_at), "durationSec": RNG.randint(60, 600) if connected else None,
            "notes": RNG.choice(NOTES.get(outcome, [None])),
        })
        return attempt_id

    def callback(self, client: str, agent: str, requested: datetime, due: datetime, *, status: str = "OPEN",
                 resolved_by: str | None = None, resolved_at: datetime | None = None) -> None:
        source = self.attempt(client, agent, requested, "CALLBACK_REQUESTED", callback_at=due)
        self.callbacks.append({
            "callbackId": uid("callback", source), "clientId": client, "agentId": agent, "dueAt": iso(due),
            "sourceAttemptId": source, "status": status, "resolvedByAttemptId": resolved_by,
            "resolvedAt": iso(resolved_at),
        })

    def closure(self, client: str, reason: str, by: str, when: datetime, source: str | None) -> None:
        self.closures.append({
            "closureId": uid("closure", client), "clientId": client, "reason": reason, "closedBy": by,
            "closedAt": iso(when), "sourceAttemptId": source,
        })

    def history(self, client: str, agent: str, count: int, oldest_days: int) -> None:
        """`count` older contacts, at least two days apart, none in the last 35 days."""
        days = sorted(RNG.sample(range(36, oldest_days, 2), count), reverse=True)
        for day in days:
            channel = RNG.choice(["PHONE", "PHONE", "PHONE", "SMS", "EMAIL", "BRANCH"])
            if channel == "BRANCH":
                self.attempt(client, agent, at(day, RNG.randint(10, 16)), "CONNECTED", channel=channel,
                             direction="INBOUND", purpose="SERVICE")
                continue
            outcome = RNG.choice(["CONNECTED", "CONNECTED", "NO_ANSWER", "INTERESTED"])
            self.attempt(client, agent, at(day, RNG.randint(9, 17), RNG.choice([0, 15, 30, 45])), outcome,
                         channel=channel)


def build() -> dict:
    seed = Seed()
    c = [None] + [seed.client(n, MAYA if n <= 16 else BEN) for n in range(1, 25)]

    # Maya's queue today: one overdue callback and two due later today.
    seed.history(c[1], MAYA, 3, 300)
    seed.callback(c[1], MAYA, at(4, 11), at(1, 15))
    seed.history(c[2], MAYA, 4, 360)
    seed.callback(c[2], MAYA, at(3, 14, 30), at(0, 10, 30))
    seed.history(c[3], MAYA, 2, 200)
    seed.callback(c[3], MAYA, at(2, 9, 45), at(0, 16))
    # Due in three days: on the Follow-ups list, not in today's queue.
    seed.history(c[4], MAYA, 3, 250)
    seed.callback(c[4], MAYA, at(1, 10), at(-3, 11))

    # Said not interested five days ago: an outbound contact now breaks COOLDOWN.
    seed.history(c[5], MAYA, 2, 300)
    seed.attempt(c[5], MAYA, at(5, 10, 15), "NOT_INTERESTED")
    # Contacted four times in the last thirty days: an outbound contact now breaks ROLLING_LIMIT.
    for day, outcome in ((25, "NO_ANSWER"), (18, "NO_ANSWER"), (10, "CONNECTED"), (3, "INTERESTED")):
        seed.attempt(c[6], MAYA, at(day, 11), outcome)
    # Asked not to be contacted: closed, outbound contact is a hard block.
    seed.history(c[7], MAYA, 3, 400)
    dnc = seed.attempt(c[7], MAYA, at(20, 15), "DO_NOT_CONTACT")
    seed.closure(c[7], "DO_NOT_CONTACT", MAYA, at(20, 15), dnc)
    # Closed by an administrator in an earlier release.
    seed.history(c[8], MAYA, 2, 500)
    seed.closure(c[8], "DECEASED", NADIA, at(30, 9, 30), None)

    # Resolved callbacks, as history: one done by the follow-up call, one replaced by a new request.
    seed.history(c[9], MAYA, 2, 300)
    follow_up = seed.attempt(c[9], MAYA, at(12, 10), "CONNECTED")
    seed.callback(c[9], MAYA, at(14, 16), at(12, 10), status="DONE", resolved_by=follow_up,
                  resolved_at=at(12, 10, 5))
    seed.callback(c[10], MAYA, at(50, 11), at(47, 11), status="CANCELLED", resolved_at=at(49, 15))
    seed.attempt(c[10], MAYA, at(49, 15), "CONNECTED", channel="BRANCH", direction="INBOUND", purpose="SERVICE")

    # Maya's other clients: history only, a few contacted this week.
    for n in range(11, 17):
        seed.history(c[n], MAYA, RNG.randint(2, 5), 420)
        if n % 2:
            seed.attempt(c[n], MAYA, at(1 + n % 3, 10 + n % 6), RNG.choice(["CONNECTED", "NO_ANSWER"]))

    # Ben: a callback due today and history, never in Maya's lists.
    seed.history(c[17], BEN, 3, 300)
    seed.callback(c[17], BEN, at(2, 15), at(0, 11))
    for n in range(18, 25):
        seed.history(c[n], BEN, RNG.randint(2, 5), 420)

    seed.attempts.sort(key=lambda a: (a["occurredAt"], a["attemptId"]))
    fixture = {
        "anchor": ANCHOR.isoformat(),
        "generatedBy": "seed-tools/generate_seed.py",
        "agents": AGENTS,
        "clients": seed.clients,
        "attempts": seed.attempts,
        "closures": seed.closures,
        "callbacks": seed.callbacks,
    }
    check(fixture)
    return fixture


def check(fixture: dict) -> None:
    """The invariants the database and the contact rules hold; any failure aborts the run."""
    attempts = {a["attemptId"]: a for a in fixture["attempts"]}
    owners = {c["clientId"]: c["owningAgentId"] for c in fixture["clients"]}
    anchor_start = iso(datetime.combine(ANCHOR, time(0), SGT))
    days: set[tuple[str, str]] = set()
    for a in fixture["attempts"]:
        assert a["clientId"] in owners and a["agentId"] == owners[a["clientId"]], a
        assert a["occurredAt"] < anchor_start, f"attempt on or after the anchor day: {a}"
        assert (a["outcome"] == "CALLBACK_REQUESTED") == (a["callbackAt"] is not None), a
        assert a["outcome"] != "NO_ANSWER" or (a["direction"] == "OUTBOUND" and a["channel"] != "BRANCH"), a
        assert a["purpose"] in ("RELATIONSHIP", "SERVICE"), a
        if a["direction"] == "OUTBOUND":
            moment = datetime.fromisoformat(a["occurredAt"].replace("Z", "+00:00")).astimezone(SGT)
            day = (a["clientId"], moment.date().isoformat())
            assert day not in days, f"two outbound contacts on one day: {a}"
            days.add(day)
    open_callbacks: set[str] = set()
    for cb in fixture["callbacks"]:
        source = attempts[cb["sourceAttemptId"]]
        assert source["outcome"] == "CALLBACK_REQUESTED" and source["callbackAt"] == cb["dueAt"], cb
        assert cb["agentId"] == owners[cb["clientId"]], cb
        if cb["status"] == "OPEN":
            assert cb["clientId"] not in open_callbacks, f"two open callbacks: {cb}"
            open_callbacks.add(cb["clientId"])
        if cb["resolvedByAttemptId"]:
            assert cb["resolvedByAttemptId"] in attempts, cb
    for closure in fixture["closures"]:
        later = [a for a in fixture["attempts"] if a["clientId"] == closure["clientId"]
                 and a["direction"] == "OUTBOUND" and a["occurredAt"] > closure["closedAt"]]
        assert not later, f"outbound contact after a closure: {later}"
        assert closure["sourceAttemptId"] is None or closure["sourceAttemptId"] in attempts, closure


def render(fixture: dict) -> str:
    return json.dumps(fixture, indent=1, ensure_ascii=False) + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="fail if the committed seed is stale")
    args = parser.parse_args()
    text = render(build())
    if args.check:
        if not OUTPUT.exists() or OUTPUT.read_text(encoding="utf-8") != text:
            print(f"{OUTPUT} is stale; run seed-tools/generate_seed.py", file=sys.stderr)
            return 1
        print(f"{OUTPUT} is up to date")
        return 0
    OUTPUT.write_text(text, encoding="utf-8")
    fixture = json.loads(text)
    print(f"Wrote {OUTPUT}: {len(fixture['clients'])} clients, {len(fixture['attempts'])} attempts, "
          f"{len(fixture['closures'])} closures, {len(fixture['callbacks'])} callbacks")
    return 0


if __name__ == "__main__":
    sys.exit(main())

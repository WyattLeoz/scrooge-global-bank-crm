#!/usr/bin/env python3
"""Generate the engagement-outreach demo seed (spec section 13).

    python3 seed-tools/generate_seed.py           # (re)writes src/main/resources/seed/outreach-demo.json
    python3 seed-tools/generate_seed.py --check   # exit 1 if the committed file is not what this produces
    python3 seed-tools/generate_seed.py --load 100 50 --output target/outreach-load.json
                                                  # the load-test data set (step 20); never committed

Run from services/engagement-outreach. Standard library only. Deterministic: a fixed RNG
seed and name-based UUIDs, so the same script always writes the same bytes and reviewers see
a meaningful diff.

The fixture holds FACTS ONLY: clients, campaigns, attempts, closures, suppressions and
callbacks. Engagement states, memberships and priority scores are computed by the Java
engine when the seed is loaded.

Outcome model (spec 13.6). The coefficients below are ASSUMPTIONS about synthetic clients,
not findings. Outcomes depend on client attributes and the history generated so far, never
on the priority score: this script does not compute any score and writes no
priorityAtContact. Whatever tier split the real scorer later shows is therefore a genuine
result, not one put there by the generator.

Before writing, every outbound attempt is replayed against the spec 7 contact rules at its
own time (closure, client status, unreachable, campaign window and criteria, converted,
declined, cap, pending callback, cooldown, rolling and daily limits, channel suppression).
Any violation aborts the run. The final engagement state of every client is written to
"expectations", computed by this script's own small re-implementation of spec 6, so the
Java engine is cross-checked against an independent implementation.
"""

from __future__ import annotations

import argparse
import heapq
import itertools
import json
import math
import random
import sys
import uuid
from dataclasses import dataclass, field
from datetime import date, datetime, time, timedelta, timezone
from pathlib import Path

ANCHOR = date(2026, 10, 13)
SGT = timezone(timedelta(hours=8))
# Generated attempts stop before the anchor day starts, so nothing is "in the future" whenever
# the demo is loaded. Story callbacks may fall on the anchor day.
GENERATION_END = datetime.combine(ANCHOR, time(0, 0), SGT)
# Expectations are judged at midday on the anchor day.
EXPECTATIONS_AT = datetime.combine(ANCHOR, time(12, 0), SGT)
HISTORY_START = ANCHOR - timedelta(days=548)  # about 18 months

RNG = random.Random(301)
NAMESPACE = uuid.UUID("6f1c2a52-4c2e-4f4e-9b7a-0e5d2c1b0a99")
OUTPUT = Path("src/main/resources/seed/outreach-demo.json")

MAYA = "a1111111-1111-4111-8111-111111111111"
BEN = "b2222222-2222-4222-8222-222222222222"
NADIA = "c3333333-3333-4333-8333-333333333333"

# Spec 7 defaults (application.yml crm.outreach.rules).
QUIET_AFTER_MONTHS = 6
DORMANT_AFTER_MONTHS = 12
UNREACHABLE_AFTER_FAILURES = 3
COOLDOWN_DAYS = 30
ROLLING_LIMIT = 4
ROLLING_WINDOW = timedelta(days=30)

REACHED = {
    "CONNECTED",
    "CALLBACK_REQUESTED",
    "NOT_INTERESTED",
    "INTERESTED",
    "CONVERTED",
    "DO_NOT_CONTACT",
}
DEPOSIT_BANDS = ["BELOW_10K", "SGD_10K_50K", "SGD_50K_PLUS"]


def uid(*parts: object) -> str:
    return str(uuid.uuid5(NAMESPACE, ":".join(str(p) for p in parts)))


# --- campaigns (spec 8.2) -----------------------------------------------------------------

FD = "ca000000-0000-4000-8000-000000000001"
BIZ = "ca000000-0000-4000-8000-000000000002"
REACT = "ca000000-0000-4000-8000-000000000003"
SB = "ca000000-0000-4000-8000-000000000004"
YS = "ca000000-0000-4000-8000-000000000005"


def cond(field_name: str, op: str, value: object) -> dict:
    return {"field": field_name, "op": op, "value": value}


CAMPAIGNS = [
    {
        "campaignId": FD,
        "name": "12-month Fixed Deposit Promo",
        "kind": "SALES",
        "product": "FIXED_DEPOSIT",
        "status": "ACTIVE",
        "startDate": "2026-10-01",
        "endDate": "2026-12-31",
        "attemptCap": 3,
        "description": "4.1% p.a. on a 12-month fixed deposit for existing savers.",
        "criteria": {
            "all": [
                cond("ageYears", "gte", 25),
                cond("accountTypes", "includes", "Savings"),
                cond("depositBand", "gte", "SGD_10K_50K"),
                cond("engagementState", "in", ["ACTIVE", "QUIET"]),
                cond("convertedProducts", "excludes", "FIXED_DEPOSIT"),
            ]
        },
        "productFit": [
            {
                "label": "Opened with SGD 50,000+",
                "condition": cond("depositBand", "gte", "SGD_50K_PLUS"),
            },
            {
                "label": "Client for 3+ years",
                "condition": cond("tenureMonths", "gte", 36),
            },
        ],
    },
    {
        "campaignId": BIZ,
        "name": "Business Account Cross-sell",
        "kind": "SALES",
        "product": "BUSINESS_ACCOUNT",
        "status": "ACTIVE",
        "startDate": "2026-09-15",
        "endDate": "2026-12-15",
        "attemptCap": 3,
        "description": "Business account for established personal-banking clients.",
        "criteria": {
            "all": [
                cond("ageYears", "between", [25, 65]),
                cond("accountTypes", "includes", "Checking"),
                cond("accountTypes", "excludes", "Business"),
                cond("tenureMonths", "gte", 12),
            ]
        },
        "productFit": [
            {
                "label": "Holds 2+ accounts",
                "condition": cond("activeAccountCount", "gte", 2),
            },
        ],
    },
    {
        "campaignId": REACT,
        "name": "Relationship Reactivation",
        "kind": "LIFECYCLE",
        "product": None,
        "status": "ACTIVE",
        "startDate": "2025-01-01",
        "endDate": None,
        "attemptCap": 3,
        "description": "Check in with clients we have not spoken to for six months or more.",
        "criteria": {"all": [cond("engagementState", "in", ["QUIET", "DORMANT"])]},
        "productFit": [],
    },
    {
        "campaignId": SB,
        "name": "Savings Booster Q1",
        "kind": "SALES",
        "product": "SAVINGS_ACCOUNT",
        "status": "ENDED",
        "startDate": "2026-01-05",
        "endDate": "2026-03-31",
        "attemptCap": 3,
        "description": "Bonus interest on new savings balances, Q1 2026.",
        "criteria": {"all": [cond("ageYears", "gte", 21)]},
        "productFit": [],
    },
    {
        "campaignId": YS,
        "name": "Young Savers",
        "kind": "SALES",
        "product": "SAVINGS_ACCOUNT",
        "status": "DRAFT",
        "startDate": "2026-11-01",
        "endDate": "2027-01-31",
        "attemptCap": 3,
        "description": "First savings account for clients aged 21 to 30.",
        "criteria": {
            "all": [
                cond("ageYears", "between", [21, 30]),
                cond("accountTypes", "excludes", "Savings"),
            ]
        },
        "productFit": [],
    },
]
CAMPAIGN_BY_ID = {c["campaignId"]: c for c in CAMPAIGNS}


# --- time and month arithmetic (same rules as the Java BusinessCalendar) --------------------


def plus_months(d: date, months: int) -> date:
    total = d.month - 1 + months
    year, month = d.year + total // 12, total % 12 + 1
    last_day = (date(year + month // 12, month % 12 + 1, 1) - timedelta(days=1)).day
    return date(year, month, min(d.day, last_day))


def whole_months(start: date, end: date) -> int:
    if end <= start:
        return 0
    months = (end.year - start.year) * 12 + end.month - start.month
    if end.day < start.day:
        months -= 1
    return months + 1 if plus_months(start, months + 1) <= end else months


def at(day: str, hh: int, mm: int = 0) -> datetime:
    return datetime.combine(date.fromisoformat(day), time(hh, mm), SGT)


def iso(moment: datetime) -> str:
    return moment.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def business_time(day: date) -> datetime:
    """A random time in SGT business hours (Mon-Sat 09:00-20:00) on or after day."""
    while day.weekday() == 6:
        day += timedelta(days=1)
    return datetime.combine(
        day, time(RNG.randint(9, 19), RNG.choice([0, 10, 15, 20, 30, 40, 45, 50])), SGT
    )


# --- clients and their simulated history ----------------------------------------------------


@dataclass
class Client:
    client_id: str
    owner: str
    name: str
    dob: date
    start: date
    account_types: list[str]
    deposit: int
    lifecycle: str = "ACTIVE"
    verification: str = "APPROVED"
    story: str | None = None
    # Generator-only, never written: the hidden drivers of the outcome model.
    propensity: float = 0.5
    taste: float = 0.0
    target: str = "ACTIVE"
    attempts: list[dict] = field(default_factory=list)
    closure: dict | None = None
    suppressed: set[str] = field(default_factory=set)
    callback: dict | None = None

    @property
    def active_accounts(self) -> int:
        return len(self.account_types)

    def age_on(self, day: date) -> int:
        return (
            day.year
            - self.dob.year
            - ((day.month, day.day) < (self.dob.month, self.dob.day))
        )

    def band(self) -> str:
        return (
            DEPOSIT_BANDS[0]
            if self.deposit < 10_000
            else DEPOSIT_BANDS[1]
            if self.deposit < 50_000
            else DEPOSIT_BANDS[2]
        )


def before(client: Client, moment: datetime) -> list[dict]:
    return [a for a in client.attempts if a["_at"] < moment]


def engagement(client: Client, moment: datetime) -> tuple[str, int, datetime]:
    """Spec 6: (state, failures since dormant, last activity) at moment."""
    history = before(client, moment)
    activity = [datetime.combine(client.start, time(0, 0), SGT)]
    activity += [
        a["_at"]
        for a in history
        if a["outcome"] in REACHED or a["direction"] == "INBOUND"
    ]
    last_activity = max(activity)
    months = whole_months(last_activity.date(), moment.date())
    dormant_since = datetime.combine(
        plus_months(last_activity.date(), DORMANT_AFTER_MONTHS), time(0, 0), SGT
    )
    failures = sum(
        1
        for a in history
        if a["direction"] == "OUTBOUND"
        and a["channel"] == "PHONE"
        and a["outcome"] == "NO_ANSWER"
        and a["_at"] >= dormant_since
    )
    # A closure applies from the moment after it: the DO_NOT_CONTACT attempt that creates one
    # is itself allowed. (The Java write path checks rules before inserting the closure.)
    if client.closure is not None and client.closure["_at"] < moment:
        return "CLOSED", 0, last_activity
    if months < QUIET_AFTER_MONTHS:
        return "ACTIVE", 0, last_activity
    if months < DORMANT_AFTER_MONTHS:
        return "QUIET", 0, last_activity
    if failures >= UNREACHABLE_AFTER_FAILURES:
        return "UNREACHABLE", failures, last_activity
    return "DORMANT", failures, last_activity


def converted_products(client: Client, moment: datetime) -> set[str]:
    return {
        CAMPAIGN_BY_ID[a["campaignId"]]["product"]
        for a in before(client, moment)
        if a["outcome"] == "CONVERTED"
        and a["campaignId"]
        and CAMPAIGN_BY_ID[a["campaignId"]]["product"]
    }


def matches(criteria: dict, client: Client, moment: datetime, state: str) -> bool:
    """A small evaluator for the criteria language, so the campaign JSON is the single source."""
    day = moment.date()
    values = {
        "ageYears": client.age_on(day),
        "tenureMonths": whole_months(client.start, day),
        "engagementState": state,
        "accountTypes": set(client.account_types),
        "activeAccountCount": client.active_accounts,
        "depositBand": DEPOSIT_BANDS.index(client.band()),
        "convertedProducts": converted_products(client, moment),
    }
    for c in criteria["all"]:
        v, op, want = values[c["field"]], c["op"], c["value"]
        if c["field"] == "depositBand":
            want = DEPOSIT_BANDS.index(want)
        ok = {
            "gte": lambda: v >= want,
            "lte": lambda: v <= want,
            "eq": lambda: v == want,
            "between": lambda: want[0] <= v <= want[1],
            "in": lambda: v in want,
            "notIn": lambda: v not in want,
            "includes": lambda: want in v,
            "excludes": lambda: want not in v,
        }[op]()
        if not ok:
            return False
    return True


def violations(
    client: Client, moment: datetime, campaign_id: str | None, channel: str
) -> list[str]:
    """Spec 7 rules for an OUTBOUND attempt at moment, judged on the history before it."""
    found = []
    state, _, _ = engagement(client, moment)
    history = before(client, moment)
    outbound = [a for a in history if a["direction"] == "OUTBOUND"]
    if client.lifecycle != "ACTIVE" or client.verification != "APPROVED":
        found.append("CLIENT_NOT_ACTIVE")
    if state in ("CLOSED", "UNREACHABLE"):
        found.append(state)
    if channel in client.suppressed:
        found.append("CHANNEL_SUPPRESSED")
    if campaign_id is not None:
        campaign = CAMPAIGN_BY_ID[campaign_id]
        end = campaign["endDate"]
        in_window = date.fromisoformat(campaign["startDate"]) <= moment.date() and (
            end is None or moment.date() <= date.fromisoformat(end)
        )
        if campaign["status"] == "DRAFT" or not in_window:
            found.append("CAMPAIGN_NOT_RUNNING")
        if not matches(campaign["criteria"], client, moment, state):
            found.append("CRITERIA_NOT_MET")
        in_campaign = [a for a in history if a["campaignId"] == campaign_id]
        if any(a["outcome"] == "CONVERTED" for a in in_campaign):
            found.append("ALREADY_CONVERTED")
        if any(a["outcome"] == "NOT_INTERESTED" for a in in_campaign):
            found.append("DECLINED")
        if (
            sum(1 for a in in_campaign if a["direction"] == "OUTBOUND")
            >= campaign["attemptCap"]
        ):
            found.append("CAMPAIGN_CAP")
    if callback_pending(client, moment):
        found.append("CALLBACK_PENDING")
    declines = [a["_at"] for a in history if a["outcome"] == "NOT_INTERESTED"]
    if declines and moment < max(declines) + timedelta(days=COOLDOWN_DAYS):
        found.append("COOLDOWN")
    if sum(1 for a in outbound if a["_at"] > moment - ROLLING_WINDOW) >= ROLLING_LIMIT:
        found.append("ROLLING_LIMIT")
    # Stricter than spec 7 on purpose: at most one outbound contact per SGT day, any campaign.
    if any(a["_at"].date() == moment.date() for a in outbound):
        found.append("DAILY_LIMIT")
    return found


def callback_pending(client: Client, moment: datetime) -> bool:
    """A callback requested before moment, due after it, and not yet resolved at moment."""
    return any(
        cb["clientId"] == client.client_id
        and cb["_created"] < moment < cb["_due"]
        and (cb["_resolved"] is None or cb["_resolved"] >= moment)
        for cb in callbacks
    )


# --- recording facts --------------------------------------------------------------------------

callbacks: list[dict] = []
closures: list[dict] = []
suppressions: list[dict] = []
NOTES = {
    "CONNECTED": [
        "General check-in, no changes needed.",
        "Discussed upcoming travel; no action.",
        "Updated on recent account activity.",
    ],
    "NO_ANSWER": ["No answer.", "Voicemail, no message left.", "Phone rang out."],
    "CALLBACK_REQUESTED": [
        "Busy, asked to call back.",
        "In a meeting, call back later.",
    ],
    "NOT_INTERESTED": [
        "Not interested at the moment.",
        "Prefers to keep funds liquid.",
    ],
    "INTERESTED": [
        "Interested, wants details by email.",
        "Asked about rates and tenure.",
    ],
    "CONVERTED": ["Signed up during the call.", "Opened the product at the branch."],
    "DO_NOT_CONTACT": ["Asked not to be contacted again."],
}


def record(
    client: Client,
    moment: datetime,
    outcome: str,
    *,
    channel: str = "PHONE",
    direction: str = "OUTBOUND",
    campaign_id: str | None = None,
    callback_at: datetime | None = None,
    notes: str | None = None,
) -> dict:
    """Append one attempt and apply its side effects (spec 9 step 6)."""
    if campaign_id is None:
        purpose = "SERVICE" if direction == "INBOUND" else "RELATIONSHIP"
    else:
        purpose = (
            "CAMPAIGN"
            if CAMPAIGN_BY_ID[campaign_id]["kind"] == "SALES"
            else "RELATIONSHIP"
        )
    attempt_id = uid("attempt", client.client_id, len(client.attempts))
    if channel == "PHONE":
        duration = 0 if outcome == "NO_ANSWER" else RNG.randint(60, 600)
    elif channel == "BRANCH":
        duration = RNG.randint(300, 1800)
    else:
        duration = None
    attempt = {
        "attemptId": attempt_id,
        "clientId": client.client_id,
        "agentId": client.owner,
        "campaignId": campaign_id,
        "direction": direction,
        "channel": channel,
        "purpose": purpose,
        "outcome": outcome,
        "occurredAt": iso(moment),
        "callbackAt": iso(callback_at) if callback_at else None,
        "durationSec": duration,
        "notes": notes or RNG.choice(NOTES[outcome]),
        "_at": moment,
    }
    # Spec 9 step 6: a new callback request cancels the open one; any other attempt completes it.
    if client.callback is not None and moment >= client.callback["_created"]:
        if outcome == "CALLBACK_REQUESTED":
            client.callback.update(
                status="CANCELLED", resolvedAt=iso(moment), _resolved=moment
            )
        else:
            client.callback.update(
                status="DONE",
                resolvedByAttemptId=attempt_id,
                resolvedAt=iso(moment),
                _resolved=moment,
            )
        client.callback = None
    client.attempts.append(attempt)
    if outcome == "CALLBACK_REQUESTED":
        cb = {
            "callbackId": uid("callback", attempt_id),
            "clientId": client.client_id,
            "agentId": client.owner,
            "campaignId": campaign_id,
            "dueAt": iso(callback_at),
            "sourceAttemptId": attempt_id,
            "status": "OPEN",
            "resolvedByAttemptId": None,
            "resolvedAt": None,
            "_created": moment,
            "_due": callback_at,
            "_resolved": None,
        }
        callbacks.append(cb)
        client.callback = cb
    if outcome == "DO_NOT_CONTACT":
        add_closure(client, "DO_NOT_CONTACT", client.owner, moment, attempt_id)
    return attempt


def add_closure(
    client: Client,
    reason: str,
    by: str,
    moment: datetime,
    source_attempt: str | None = None,
) -> None:
    client.closure = {
        "closureId": uid("closure", client.client_id),
        "clientId": client.client_id,
        "reason": reason,
        "closedBy": by,
        "closedAt": iso(moment),
        "sourceAttemptId": source_attempt,
        "_at": moment,
    }
    closures.append(client.closure)


def suppress(client: Client, channel: str, source: str, moment: datetime) -> None:
    client.suppressed.add(channel)
    suppressions.append(
        {
            "clientId": client.client_id,
            "channel": channel,
            "source": source,
            "createdAt": iso(moment),
            "expiresAt": None,
        }
    )


def story_attempt(
    client: Client, moment: datetime, outcome: str, **kwargs: object
) -> None:
    """A hand-scripted attempt. Outbound ones must obey the rules like any other."""
    if kwargs.get("direction", "OUTBOUND") == "OUTBOUND":
        broken = violations(
            client, moment, kwargs.get("campaign_id"), kwargs.get("channel", "PHONE")
        )
        if broken:
            raise SystemExit(f"story {client.story} at {moment}: breaks {broken}")
    record(client, moment, outcome, **kwargs)


# --- story clients (spec 13.3), all Maya's ------------------------------------------------------


def story(
    n: int, key: str, name: str, dob: str, start: str, types: list[str], deposit: int
) -> Client:
    return Client(
        f"5e1e0000-0000-4000-8000-{n:012d}",
        MAYA,
        name,
        date.fromisoformat(dob),
        date.fromisoformat(start),
        types,
        deposit,
        story=key,
    )


def stories() -> list[Client]:
    tan = story(
        1,
        "tan-wei-ling",
        "Tan Wei Ling",
        "1988-05-14",
        "2017-02-01",
        ["Savings"],
        62_000,
    )
    # Six calls in the last year, four answered; converted in Savings Booster Q1; nothing since.
    story_attempt(tan, at("2025-11-03", 11), "NO_ANSWER")
    story_attempt(tan, at("2025-11-20", 15), "CONNECTED")
    story_attempt(tan, at("2025-12-05", 10, 30), "NO_ANSWER")
    story_attempt(tan, at("2026-01-15", 14), "INTERESTED", campaign_id=SB)
    story_attempt(tan, at("2026-02-02", 16), "CONNECTED")
    story_attempt(tan, at("2026-02-11", 11, 20), "CONVERTED", campaign_id=SB)

    rajesh = story(
        2,
        "rajesh-kumar",
        "Rajesh Kumar",
        "1974-03-02",
        "2010-06-15",
        ["Savings", "Checking"],
        30_000,
    )
    story_attempt(rajesh, at("2025-03-10", 10), "CONNECTED")
    story_attempt(rajesh, at("2025-08-04", 16, 30), "CONNECTED")
    # Dormant since 4 Aug 2026. Two unanswered reactivation calls; the last 8 days before the
    # anchor, so it is outside RECENT_CONTACT's 7 days and his score is exactly 44.
    story_attempt(rajesh, at("2026-09-10", 10), "NO_ANSWER", campaign_id=REACT)
    story_attempt(rajesh, at("2026-10-05", 15, 45), "NO_ANSWER", campaign_id=REACT)

    ahmad = story(
        3,
        "ahmad-fadzil",
        "Ahmad Fadzil",
        "1983-09-21",
        "2019-04-10",
        ["Savings", "Checking"],
        25_000,
    )
    story_attempt(ahmad, at("2025-11-12", 11), "CONNECTED")
    story_attempt(ahmad, at("2026-08-18", 14, 15), "CONNECTED")

    siti = story(
        4, "siti-aminah", "Siti Aminah", "1979-12-03", "2014-07-22", ["Savings"], 18_000
    )
    story_attempt(siti, at("2026-03-04", 10), "CONNECTED")
    story_attempt(
        siti,
        at("2026-10-10", 15, 10),
        "CALLBACK_REQUESTED",
        callback_at=at("2026-10-12", 18),
        notes="Asked us to call back on Monday evening.",
    )

    marcus = story(
        5,
        "marcus-lim",
        "Marcus Lim",
        "1990-02-17",
        "2020-11-05",
        ["Savings", "Checking"],
        12_000,
    )
    story_attempt(marcus, at("2026-06-22", 12), "CONNECTED")
    story_attempt(
        marcus,
        at("2026-10-09", 11, 30),
        "CALLBACK_REQUESTED",
        callback_at=at("2026-10-13", 16),
        notes="Call back Tuesday at 4 pm.",
    )

    vincent = story(
        6,
        "vincent-teo",
        "Vincent Teo",
        "1966-06-30",
        "2008-03-14",
        ["Savings", "Checking"],
        85_000,
    )
    story_attempt(vincent, at("2025-02-18", 10, 40), "CONNECTED")
    story_attempt(vincent, at("2025-08-12", 17), "CONNECTED")

    nurul = story(
        7, "nurul-huda", "Nurul Huda", "1995-04-08", "2021-01-19", ["Savings"], 15_000
    )
    suppress(nurul, "PHONE", "DNC_REGISTRY", at("2025-11-01", 9))
    story_attempt(nurul, at("2026-04-07", 10), "CONNECTED", channel="EMAIL")
    story_attempt(nurul, at("2026-09-15", 11), "CONNECTED", channel="EMAIL")

    daniel = story(
        8,
        "daniel-koh",
        "Daniel Koh",
        "1985-08-25",
        "2016-05-03",
        ["Savings", "Checking"],
        40_000,
    )
    story_attempt(daniel, at("2026-05-19", 15), "CONNECTED")
    story_attempt(
        daniel,
        at("2026-10-03", 11),
        "NOT_INTERESTED",
        campaign_id=FD,
        notes="Not interested in locking funds for 12 months.",
    )

    grace = story(
        9,
        "grace-lim",
        "Grace Lim",
        "1981-01-30",
        "2015-09-09",
        ["Savings", "Checking"],
        22_000,
    )
    story_attempt(grace, at("2026-02-10", 10), "CONNECTED")
    story_attempt(grace, at("2026-09-16", 10, 15), "NO_ANSWER", campaign_id=BIZ)
    story_attempt(grace, at("2026-09-25", 14, 40), "NO_ANSWER", campaign_id=BIZ)
    story_attempt(
        grace,
        at("2026-10-06", 16, 20),
        "CONNECTED",
        campaign_id=BIZ,
        notes="Will think about a business account after her shop opens.",
    )

    hafiz = story(
        10,
        "hafiz-rahman",
        "Hafiz Rahman",
        "1972-11-11",
        "2009-02-02",
        ["Savings"],
        15_000,
    )
    story_attempt(hafiz, at("2024-12-02", 11), "CONNECTED")
    story_attempt(hafiz, at("2025-05-20", 10), "CONNECTED")
    for day in ("2026-06-15", "2026-07-20", "2026-08-24"):
        story_attempt(hafiz, at(day, 11), "NO_ANSWER", campaign_id=REACT)

    boon = story(
        11,
        "lim-boon-huat",
        "Lim Boon Huat",
        "1941-07-04",
        "2001-03-12",
        ["Savings"],
        120_000,
    )
    story_attempt(
        boon,
        at("2026-03-16", 10, 30),
        "CONNECTED",
        channel="BRANCH",
        direction="INBOUND",
        notes="Visited the branch to update his address.",
    )
    add_closure(boon, "DECEASED", NADIA, at("2026-08-20", 9, 30))

    farah = story(
        12,
        "farah-ismail",
        "Farah Ismail",
        "1992-10-01",
        "2018-12-01",
        ["Savings"],
        11_000,
    )
    story_attempt(farah, at("2026-01-20", 13), "CONNECTED")
    story_attempt(farah, at("2026-09-02", 10), "DO_NOT_CONTACT")

    return [
        tan,
        rajesh,
        ahmad,
        siti,
        marcus,
        vincent,
        nurul,
        daniel,
        grace,
        hafiz,
        boon,
        farah,
    ]


# Hand-written expectations for spec 13.3. Engagement is also derived for every client below;
# memberships and scores are asserted once the membership engine exists (step 10). Marcus's
# memberships depend on the time of day (his callback is due at 16:00), so none are listed.
STORY_EXPECTATIONS = {
    "tan-wei-ling": (
        "QUIET",
        {
            "12-month Fixed Deposit Promo": "ELIGIBLE",
            "Relationship Reactivation": "ELIGIBLE",
            "Business Account Cross-sell": "INELIGIBLE",
        },
        {"12-month Fixed Deposit Promo": 85},
    ),
    "rajesh-kumar": (
        "DORMANT",
        {
            "Relationship Reactivation": "ELIGIBLE",
            "12-month Fixed Deposit Promo": "INELIGIBLE",
        },
        {"Relationship Reactivation": 44},
    ),
    "ahmad-fadzil": (
        "ACTIVE",
        {
            "12-month Fixed Deposit Promo": "ELIGIBLE",
            "Business Account Cross-sell": "ELIGIBLE",
        },
        {},
    ),
    "siti-aminah": ("ACTIVE", {"12-month Fixed Deposit Promo": "ELIGIBLE"}, {}),
    "marcus-lim": ("ACTIVE", {}, {}),
    "vincent-teo": (
        "DORMANT",
        {"Relationship Reactivation": "ELIGIBLE"},
        {"Relationship Reactivation": 70},
    ),
    "nurul-huda": ("ACTIVE", {"12-month Fixed Deposit Promo": "ELIGIBLE"}, {}),
    "daniel-koh": (
        "ACTIVE",
        {
            "12-month Fixed Deposit Promo": "DECLINED",
            "Business Account Cross-sell": "LIMITED",
        },
        {},
    ),
    "grace-lim": (
        "ACTIVE",
        {
            "Business Account Cross-sell": "CAPPED",
            "12-month Fixed Deposit Promo": "ELIGIBLE",
        },
        {},
    ),
    "hafiz-rahman": ("UNREACHABLE", {"Relationship Reactivation": "SUPPRESSED"}, {}),
    "lim-boon-huat": (
        "CLOSED",
        {
            "Relationship Reactivation": "SUPPRESSED",
            "12-month Fixed Deposit Promo": "SUPPRESSED",
        },
        {},
    ),
    "farah-ismail": ("CLOSED", {"12-month Fixed Deposit Promo": "SUPPRESSED"}, {}),
}


# --- generated clients ----------------------------------------------------------------------------

NAMES = [
    "Aaron Tan",
    "Benjamin Ong",
    "Chen Mei Ling",
    "Darren Goh",
    "Elaine Chua",
    "Faisal Osman",
    "Gabriel Ng",
    "Hannah Lee",
    "Irfan Hakim",
    "Jasmine Yeo",
    "Kelvin Sim",
    "Lakshmi Pillai",
    "Melvin Chew",
    "Nadia Salleh",
    "Oliver Wong",
    "Priya Nair",
    "Qistina Yusof",
    "Ryan Phua",
    "Sarah Toh",
    "Terence Lau",
    "Umar Sani",
    "Valerie Ho",
    "Wei Jie Lim",
    "Xavier Loh",
    "Yvonne Seah",
    "Zainal Abidin",
    "Amanda Koh",
    "Bryan Quek",
    "Cheryl Ang",
    "Dinesh Kumar",
    "Evelyn Foo",
    "Fiona Tay",
    "Gerald Soh",
    "Hui Min Low",
    "Ivan Chong",
    "Joanne Kwek",
    "Kumar Raj",
    "Li Ting Chan",
    "Marcus Ee",
    "Nicole Heng",
    "Oscar Lim",
    "Pei Shan Teo",
    "Rachel Wee",
    "Samuel Pang",
    "Tasha Rahim",
    "Vijay Menon",
    "Wendy Ng",
    "Yusuf Ali",
]


def generated_client(index: int, owner: str, name: str | None = None) -> Client:
    name = name or NAMES[index]
    age = RNG.randint(22, 70)
    dob = ANCHOR - timedelta(days=age * 365 + RNG.randint(0, 364))
    start = date(2012, 1, 1) + timedelta(
        days=RNG.randint(0, (date(2025, 9, 1) - date(2012, 1, 1)).days)
    )
    types = [
        t
        for t, p in (("Savings", 0.8), ("Checking", 0.55), ("Business", 0.12))
        if RNG.random() < p
    ]
    types = types or ["Savings"]
    band = RNG.random()
    deposit = (
        RNG.randint(10, 99)
        if band < 0.35
        else RNG.randint(100, 499)
        if band < 0.8
        else RNG.randint(500, 1500)
    ) * 100
    client = Client(uid("client", name), owner, name, dob, start, types, deposit)
    client.target = RNG.choices(["ACTIVE", "QUIET", "DORMANT"], weights=[55, 25, 20])[0]
    drifting = client.target != "ACTIVE"
    client.propensity = min(max(RNG.uniform(0.15, 0.75) - 0.15 * drifting, 0.05), 0.9)
    client.taste = RNG.gauss(0, 0.6)
    return client


def sigmoid(z: float) -> float:
    return 1 / (1 + math.exp(-z))


def draw_outcome(
    client: Client, moment: datetime, channel: str, campaign_id: str | None
) -> str:
    """Spec 13.6. Attributes and history only; the score is never consulted."""
    reach = client.propensity * (1.0 if channel == "PHONE" else 0.6)
    if RNG.random() >= reach:
        return "NO_ANSWER"
    if campaign_id is None:
        return "CONNECTED" if RNG.random() < 0.88 else "CALLBACK_REQUESTED"
    if CAMPAIGN_BY_ID[campaign_id]["kind"] == "LIFECYCLE":
        return RNG.choices(
            ["CONNECTED", "CALLBACK_REQUESTED", "NOT_INTERESTED", "DO_NOT_CONTACT"],
            weights=[75, 15, 9, 1],
        )[0]
    history = before(client, moment)
    tried = sum(
        1
        for a in history
        if a["campaignId"] == campaign_id and a["direction"] == "OUTBOUND"
    )
    z = (
        -2.6
        + 0.9 * (client.deposit >= 50_000)
        + 0.4 * (10_000 <= client.deposit < 50_000)
        + 1.1 * any(a["outcome"] == "CONVERTED" for a in history)
        + 0.3 * (whole_months(client.start, moment.date()) >= 36)
        - 0.35 * tried
        + 0.5
        * (
            30 <= client.age_on(moment.date()) <= 49
        )  # hidden: no scoring factor uses age
        + client.taste
    )  # hidden: unobserved taste
    p = sigmoid(z)
    u = RNG.random()
    if u < p * 0.45:
        return "CONVERTED"
    if u < p:
        return "INTERESTED"
    return RNG.choices(
        ["NOT_INTERESTED", "CALLBACK_REQUESTED", "CONNECTED", "DO_NOT_CONTACT"],
        weights=[35, 20, 44, 1],
    )[0]


def candidates(client: Client) -> list[tuple[datetime, str | None, str]]:
    """Planned contacts (when, campaign, kind). Each is still checked against the rules when its turn comes."""
    plans = []
    begin = max(client.start, HISTORY_START)
    if client.target == "ACTIVE":
        cutoff = ANCHOR
    elif client.target == "QUIET":
        cutoff = ANCHOR - timedelta(days=RNG.randint(190, 330))
    else:
        cutoff = ANCHOR - timedelta(days=RNG.randint(370, 520))
    day = begin
    while day < cutoff:  # regular relationship contacts and the odd branch visit
        if RNG.random() < 0.25:
            plans.append(
                (
                    business_time(day + timedelta(days=RNG.randint(0, 29))),
                    None,
                    "regular",
                )
            )
        if RNG.random() < 0.04:
            plans.append(
                (
                    business_time(day + timedelta(days=RNG.randint(0, 29))),
                    None,
                    "inbound",
                )
            )
        day += timedelta(days=30)
    if cutoff > date(2026, 1, 20):  # Savings Booster Q1
        day = date(2026, 1, 5) + timedelta(days=RNG.randint(0, 14))
        for _ in range(3):
            plans.append((business_time(day), SB, "campaign"))
            day += timedelta(days=RNG.randint(7, 20))
    if client.target == "ACTIVE" and RNG.random() < 0.4:
        plans.append(
            (
                business_time(date(2026, 10, 1) + timedelta(days=RNG.randint(0, 10))),
                FD,
                "campaign",
            )
        )
    if client.target == "ACTIVE" and RNG.random() < 0.4:
        day = date(2026, 9, 15) + timedelta(days=RNG.randint(0, 12))
        for _ in range(RNG.randint(1, 2)):
            plans.append((business_time(day), BIZ, "campaign"))
            day += timedelta(days=RNG.randint(7, 12))
    day = cutoff + timedelta(days=185)  # reactivation once the client has gone quiet
    while day < ANCHOR:
        if RNG.random() < 0.35:
            plans.append((business_time(day), REACT, "campaign"))
        day += timedelta(days=RNG.randint(25, 45))
    return plans


def simulate(client: Client) -> None:
    counter = itertools.count()
    queue = [
        (when, next(counter), campaign, kind)
        for when, campaign, kind in candidates(client)
    ]
    heapq.heapify(queue)
    while queue:
        when, _, campaign_id, kind = heapq.heappop(queue)
        if when >= GENERATION_END:
            continue
        if kind == "inbound":
            if client.closure is None:
                record(client, when, "CONNECTED", channel="BRANCH", direction="INBOUND")
            continue
        channel = "PHONE" if RNG.random() < 0.85 else RNG.choice(["SMS", "EMAIL"])
        if channel in client.suppressed:
            channel = "EMAIL"
        if violations(client, when, campaign_id, channel):
            continue
        outcome = draw_outcome(client, when, channel, campaign_id)
        callback_at = None
        if outcome == "CALLBACK_REQUESTED":
            callback_at = business_time(when.date() + timedelta(days=RNG.randint(1, 5)))
            heapq.heappush(queue, (callback_at, next(counter), campaign_id, "callback"))
        record(
            client,
            when,
            outcome,
            channel=channel,
            campaign_id=campaign_id,
            callback_at=callback_at,
        )
        if outcome == "INTERESTED":  # the agent follows up in the same campaign
            follow_up = business_time(when.date() + timedelta(days=RNG.randint(3, 8)))
            heapq.heappush(queue, (follow_up, next(counter), campaign_id, "follow-up"))


# --- validation and output --------------------------------------------------------------------------


def replay_and_validate(clients: list[Client]) -> None:
    """Re-check every outbound attempt against the rules at its own time, over the final data.

    The rule checks only look at what happened before each attempt, so this catches anything
    the generation loop let through, and any hand-scripted story out of order.
    """
    for client in clients:
        for attempt in sorted(client.attempts, key=lambda a: a["_at"]):
            if attempt["direction"] == "OUTBOUND":
                broken = violations(
                    client, attempt["_at"], attempt["campaignId"], attempt["channel"]
                )
                if broken:
                    raise SystemExit(
                        f"{client.name} {attempt['occurredAt']}: breaks {broken}"
                    )


def close_stale_callbacks() -> None:
    """Generated callbacks nobody followed up become CANCELLED; only story callbacks stay open and overdue."""
    for cb in callbacks:
        story_client = cb["clientId"].startswith("5e1e0000")
        if cb["status"] == "OPEN" and cb["_due"] < GENERATION_END and not story_client:
            cb.update(status="CANCELLED", resolvedAt=cb["dueAt"], _resolved=cb["_due"])


def client_json(client: Client) -> dict:
    return {
        "clientId": client.client_id,
        "owningAgentId": client.owner,
        "displayName": client.name,
        "dateOfBirth": client.dob.isoformat(),
        "relationshipStart": client.start.isoformat(),
        "clientLifecycle": client.lifecycle,
        "verificationStatus": client.verification,
        "accountTypes": client.account_types,
        "activeAccountCount": client.active_accounts,
        "totalInitialDeposit": client.deposit,
        "story": client.story,
    }


def public(record_: dict) -> dict:
    return {k: v for k, v in record_.items() if not k.startswith("_")}


def build() -> tuple[dict, list[Client]]:
    clients = stories()
    for i in range(24):
        clients.append(generated_client(i, MAYA))
    clients[
        -1
    ].verification = "UNVERIFIED"  # one of Maya's clients is still pending verification
    for i in range(24, 48):
        clients.append(generated_client(i, BEN))
    for client in clients[12:]:
        simulate(client)
    close_stale_callbacks()
    replay_and_validate(clients)

    expectations = []
    for client in clients:
        state, failures, _ = engagement(client, EXPECTATIONS_AT)
        entry = {
            "clientId": client.client_id,
            "story": client.story,
            "state": state,
            "failedAttemptsSinceDormant": failures,
            "memberships": {},
            "scores": {},
        }
        if client.story:
            expected_state, memberships, scores = STORY_EXPECTATIONS[client.story]
            if expected_state != state:
                raise SystemExit(
                    f"story {client.story}: scripted to be {expected_state} but derives to {state}"
                )
            entry.update(memberships=memberships, scores=scores)
        expectations.append(entry)

    attempts = sorted(
        (a for c in clients for a in c.attempts),
        key=lambda a: (a["_at"], a["attemptId"]),
    )
    fixture = {
        "anchor": ANCHOR.isoformat(),
        "generatedBy": "seed-tools/generate_seed.py",
        "agents": [
            {"agentId": MAYA, "name": "Maya Lim"},
            {"agentId": BEN, "name": "Ben Koh"},
        ],
        "clients": [client_json(c) for c in clients],
        "campaigns": CAMPAIGNS,
        "attempts": [public(a) for a in attempts],
        "closures": [public(c) for c in closures],
        "suppressions": suppressions,
        "callbacks": [public(c) for c in callbacks],
        "expectations": expectations,
    }
    return fixture, clients


def build_load(agents: int, per_agent: int) -> dict:
    """The load-test data set (spec 24.4): only generated clients, same model and same rules.

    Agents and names are synthetic and numbered (agent 0..n-1, "Aaron Tan 0042"), so every id is
    still name-based and the output is deterministic for given sizes. No story clients and no
    expectations: the load test measures speed, and the demo seed already checks correctness.
    """
    owners = [uid("load-agent", n) for n in range(agents)]
    clients = []
    for n in range(agents * per_agent):
        name = f"{NAMES[n % len(NAMES)]} {n:04d}"
        clients.append(generated_client(n, owners[n // per_agent], name))
    for client in clients:
        simulate(client)
    close_stale_callbacks()
    replay_and_validate(clients)
    attempts = sorted(
        (a for c in clients for a in c.attempts),
        key=lambda a: (a["_at"], a["attemptId"]),
    )
    return {
        "anchor": ANCHOR.isoformat(),
        "generatedBy": f"seed-tools/generate_seed.py --load {agents} {per_agent}",
        "agents": [
            {"agentId": owner, "name": f"Load Agent {n:03d}"}
            for n, owner in enumerate(owners)
        ],
        "clients": [client_json(c) for c in clients],
        "campaigns": CAMPAIGNS,
        "attempts": [public(a) for a in attempts],
        "closures": [public(c) for c in closures],
        "suppressions": suppressions,
        "callbacks": [public(c) for c in callbacks],
        "expectations": [],
    }


def summary(fixture: dict) -> str:
    attempts = fixture["attempts"]
    phone = [
        a for a in attempts if a["channel"] == "PHONE" and a["direction"] == "OUTBOUND"
    ]
    mix = {
        o: round(100 * sum(1 for a in phone if a["outcome"] == o) / len(phone))
        for o in sorted(REACHED | {"NO_ANSWER"})
    }
    states: dict[str, dict[str, int]] = {}
    owner = {c["clientId"]: c["owningAgentId"] for c in fixture["clients"]}
    for e in fixture["expectations"]:
        who = "Maya" if owner[e["clientId"]] == MAYA else "Ben"
        states.setdefault(who, {}).setdefault(e["state"], 0)
        states[who][e["state"]] += 1
    sb = sum(1 for a in attempts if a["campaignId"] == SB)
    sb_mix = {
        o: sum(1 for a in attempts if a["campaignId"] == SB and a["outcome"] == o)
        for o in sorted(REACHED | {"NO_ANSWER"})
    }
    return (
        f"{len(fixture['clients'])} clients, {len(attempts)} attempts ({sb} in Savings Booster Q1), "
        f"{len(fixture['callbacks'])} callbacks, {len(fixture['closures'])} closures\n"
        f"phone outcome mix %: {mix}\nSavings Booster Q1 outcomes: {sb_mix}\nstates: {states}"
    )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument(
        "--check", action="store_true", help="fail if the committed fixture differs"
    )
    parser.add_argument(
        "--load",
        nargs=2,
        type=int,
        metavar=("AGENTS", "CLIENTS_PER_AGENT"),
        help="write the load-test data set instead of the demo seed",
    )
    parser.add_argument("--output", type=Path, help="where --load writes")
    args = parser.parse_args()
    if args.load:
        if args.check or args.output is None:
            parser.error("--load needs --output and cannot be combined with --check")
        agents, per_agent = args.load
        if agents < 1 or per_agent < 1:
            parser.error("--load sizes must be positive")
        fixture = build_load(agents, per_agent)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(fixture, ensure_ascii=False), encoding="utf-8")
        print(f"wrote {args.output}: {len(fixture['clients'])} clients, "
              f"{len(fixture['attempts'])} attempts, {len(fixture['callbacks'])} callbacks, "
              f"{len(fixture['closures'])} closures")
        return 0
    fixture, _ = build()
    text = json.dumps(fixture, indent=2, ensure_ascii=False) + "\n"
    if args.check:
        if not OUTPUT.exists() or OUTPUT.read_text(encoding="utf-8") != text:
            print(
                f"{OUTPUT} is out of date; run seed-tools/generate_seed.py",
                file=sys.stderr,
            )
            return 1
        print(f"{OUTPUT} is up to date")
        return 0
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT.write_text(text, encoding="utf-8")
    print(f"wrote {OUTPUT}\n{summary(fixture)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

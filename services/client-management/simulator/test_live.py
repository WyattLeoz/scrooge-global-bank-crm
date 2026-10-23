import base64
import json
import tempfile
import threading
import unittest
from decimal import Decimal
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from live import InvalidCursor, LiveFeed, Roster, RosterUnavailable
from server import Simulator

CLIENT = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
ACCOUNTS = [("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb", CLIENT), ("cccccccc-cccc-4ccc-8ccc-cccccccccccc", CLIENT)]
TICK = 30


class Clock:
    def __init__(self, seconds):
        self.seconds = seconds

    def __call__(self):
        return self.seconds


def write_roster(directory, accounts=ACCOUNTS):
    path = Path(directory) / "roster.json"
    path.write_text(json.dumps({"legalEntityId": "sg", "accounts": [
        {"clientId": client, "accountId": account} for account, client in accounts]}), encoding="utf-8")
    return str(path)


class LiveFeedTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.clock = Clock(1_000_000 * TICK)
        self.feed = LiveFeed(Roster(path=write_roster(self.directory.name)), TICK, clock=self.clock)

    def drain(self, cursor, limit):
        items = []
        while True:
            page = self.feed.page(cursor, limit)
            items += page["items"]
            cursor = page["nextCursor"]
            if not page["hasMore"]:
                return items, cursor

    def test_first_call_starts_from_now_with_a_resumable_cursor(self):
        page = self.feed.page(None, 100)
        self.assertEqual(page, {"items": [], "nextCursor": "live-1000000-0", "hasMore": False})

    def test_only_closed_slots_are_emitted_and_every_page_has_a_cursor(self):
        cursor = self.feed.page(None, 100)["nextCursor"]
        self.clock.seconds += 20 * TICK
        items, cursor = self.drain(cursor, 100)
        self.assertTrue(items)
        self.assertEqual(cursor.split("-")[1], "1000020")
        self.assertEqual(self.feed.page(cursor, 100), {"items": [], "nextCursor": cursor, "hasMore": False})

    def test_page_size_does_not_change_what_is_emitted(self):
        cursor = self.feed.page(None, 100)["nextCursor"]
        self.clock.seconds += 40 * TICK
        self.assertEqual(self.drain(cursor, 1), self.drain(cursor, 500))

    def test_replaying_a_cursor_returns_identical_items(self):
        cursor = self.feed.page(None, 100)["nextCursor"]
        self.clock.seconds += 10 * TICK
        self.assertEqual(self.feed.page(cursor, 5), self.feed.page(cursor, 5))

    def test_items_only_use_roster_accounts_and_valid_fields(self):
        cursor = self.feed.page(None, 100)["nextCursor"]
        self.clock.seconds += 200 * TICK
        items, _ = self.drain(cursor, 100)
        self.assertGreater(len(items), 20)
        self.assertEqual(len({item["bankTransactionId"] for item in items}), len(items))
        for item in items:
            self.assertIn((item["accountId"], item["clientId"]), ACCOUNTS)
            self.assertEqual(item["legalEntityId"], "sg")
            self.assertEqual(item["currency"], "SGD")
            self.assertIn(item["type"], ("DEPOSIT", "WITHDRAWAL"))
            self.assertIn(item["status"], ("COMPLETED", "FAILED"))
            self.assertGreater(Decimal(str(item["amount"])), 0)
            self.assertEqual(item["occurredAt"], item["sourceUpdatedAt"])

    def test_long_outage_is_capped(self):
        feed = LiveFeed(Roster(path=write_roster(self.directory.name)), TICK, max_catchup_slots=10, clock=self.clock)
        self.clock.seconds += 5000 * TICK
        page = feed.page("live-1000000-0", 500)
        self.assertEqual(page["nextCursor"].split("-")[1], str(1_000_000 + 5000))

    def test_rejects_malformed_and_future_cursors(self):
        for bad in ("demo-page-1", "live-x-0", "live-1000000", f"live-{1_000_000 + 5}-0", "live-999990-9999"):
            with self.assertRaises(InvalidCursor, msg=bad):
                self.feed.page(bad, 10)

    def test_empty_roster_emits_nothing(self):
        feed = LiveFeed(Roster(path=write_roster(self.directory.name, [])), TICK, clock=self.clock)
        self.clock.seconds += 50 * TICK
        self.assertEqual(feed.page("live-1000000-0", 100)["items"], [])

    def test_missing_roster_is_unavailable_but_a_loaded_one_survives_a_failed_refresh(self):
        with self.assertRaises(RosterUnavailable):
            Roster(path=str(Path(self.directory.name) / "missing.json")).current()
        ticks = [0]
        roster = Roster(path=write_roster(self.directory.name), ttl=1, clock=lambda: ticks[0])
        first = roster.current()
        Path(roster.path).unlink()
        ticks[0] = 5
        self.assertEqual(roster.current(), first)


class LiveServerTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.clock = Clock(1_000_000 * TICK)
        feed = LiveFeed(Roster(path=write_roster(self.directory.name)), TICK, clock=self.clock)
        self.server = Simulator(("127.0.0.1", 0), "demo-client", "demo-secret", feed)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        self.base = f"http://127.0.0.1:{self.server.server_port}"

    def get(self, path, headers=None, data=None):
        with urlopen(Request(self.base + path, headers=headers or {}, data=data)) as response:
            return response.status, json.load(response)

    def authorization(self):
        basic = base64.b64encode(b"demo-client:demo-secret").decode("ascii")
        _, token = self.get("/oauth/token", {"Authorization": "Basic " + basic},
                            b"grant_type=client_credentials&scope=core-banking%2Ftransactions.read")
        return {"Authorization": "Bearer " + token["access_token"]}

    def test_health_needs_no_token_but_changes_do(self):
        self.assertEqual(self.get("/health")[1], {"status": "ok"})
        with self.assertRaises(HTTPError) as missing:
            self.get("/transactions/changes?limit=10")
        self.assertEqual(missing.exception.code, 401)

    def test_pages_follow_the_importer_contract(self):
        headers = self.authorization()
        _, first = self.get("/transactions/changes?limit=10", headers)
        self.assertEqual(first["items"], [])
        self.clock.seconds += 30 * TICK
        _, page = self.get("/transactions/changes?limit=10&cursor=" + first["nextCursor"], headers)
        self.assertTrue(page["items"])
        self.assertIsNotNone(page["nextCursor"])
        with self.assertRaises(HTTPError) as bad:
            self.get("/transactions/changes?limit=10&cursor=demo-page-1", headers)
        self.assertEqual(bad.exception.code, 400)


if __name__ == "__main__":
    unittest.main()

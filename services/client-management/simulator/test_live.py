import io
import json
import tempfile
import unittest
from unittest import mock
from decimal import Decimal
from pathlib import Path

from live import LiveFeed, Roster, RosterUnavailable, roster_from_environment

CLIENT = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
ACCOUNTS = [("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb", CLIENT), ("cccccccc-cccc-4ccc-8ccc-cccccccccccc", CLIENT)]
TICK = 30
FIRST_SLOT = 1_000_000


def write_roster(directory, accounts=ACCOUNTS):
    path = Path(directory) / "roster.json"
    path.write_text(json.dumps({"legalEntityId": "sg", "accounts": [
        {"clientId": client, "accountId": account} for account, client in accounts]}), encoding="utf-8")
    return str(path)


class LiveFeedTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.feed = LiveFeed(Roster(path=write_roster(self.directory.name)), TICK)

    def events(self, slots, feed=None):
        feed = feed or self.feed
        roster = feed.roster.current()
        return [event for slot in range(FIRST_SLOT, FIRST_SLOT + slots) for event in feed.events(slot, roster)]

    def test_a_slot_gives_the_same_transactions_every_time(self):
        again = LiveFeed(Roster(path=write_roster(self.directory.name)), TICK)
        self.assertEqual(self.events(50), self.events(50, again))

    def test_items_only_use_roster_accounts_and_valid_fields(self):
        items = self.events(200)
        self.assertGreater(len(items), 20)
        self.assertEqual(len({item["bankTransactionId"] for item in items}), len(items))
        for item in items:
            self.assertRegex(item["bankTransactionId"], r"^SIM-\d+-\d{2}$")
            self.assertIn((item["accountId"], item["clientId"]), ACCOUNTS)
            self.assertEqual(item["legalEntityId"], "sg")
            self.assertEqual(item["currency"], "SGD")
            self.assertIn(item["type"], ("DEPOSIT", "WITHDRAWAL"))
            self.assertIn(item["status"], ("COMPLETED", "FAILED"))
            self.assertGreater(Decimal(str(item["amount"])), 0)
            self.assertEqual(item["occurredAt"], item["sourceUpdatedAt"])

    def test_a_transaction_occurs_within_its_slot(self):
        for slot in range(FIRST_SLOT, FIRST_SLOT + 50):
            for item in self.feed.events(slot, self.feed.roster.current()):
                self.assertTrue(item["bankTransactionId"].startswith(f"SIM-{slot}-"))

    def test_empty_roster_emits_nothing(self):
        feed = LiveFeed(Roster(path=write_roster(self.directory.name, [])), TICK)
        self.assertEqual(self.events(50, feed), [])

    def test_missing_roster_is_unavailable_but_a_loaded_one_survives_a_failed_refresh(self):
        with self.assertRaises(RosterUnavailable):
            Roster(path=str(Path(self.directory.name) / "missing.json")).current()
        ticks = [0]
        roster = Roster(path=write_roster(self.directory.name), ttl=1, clock=lambda: ticks[0])
        first = roster.current()
        Path(roster.path).unlink()
        ticks[0] = 5
        self.assertEqual(roster.current(), first)

    def test_the_roster_is_read_from_its_object_in_the_bank_files_bucket(self):
        body = Path(write_roster(self.directory.name)).read_bytes()
        s3 = mock.Mock()
        s3.get_object.return_value = {"Body": io.BytesIO(body)}
        boto3 = mock.Mock(client=mock.Mock(return_value=s3))
        environment = {"BANK_FILES_BUCKET": "bank-files", "DEMO_ROSTER_KEY": "roster/core-banking-roster.json", "AWS_REGION": "ap-southeast-1"}
        with mock.patch.dict("os.environ", environment, clear=True), mock.patch.dict("sys.modules", {"boto3": boto3}):
            document = roster_from_environment().current()
        boto3.client.assert_called_once_with("s3", region_name="ap-southeast-1")
        s3.get_object.assert_called_once_with(Bucket="bank-files", Key="roster/core-banking-roster.json")
        self.assertEqual(document, Roster(path=write_roster(self.directory.name)).current())


if __name__ == "__main__":
    unittest.main()

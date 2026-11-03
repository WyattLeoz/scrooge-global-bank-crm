import io
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from decimal import Decimal
from pathlib import Path
from unittest import mock

from files import BACKFILL_WINDOWS, HEADER, WINDOW_SECONDS, DirectoryStore, S3Store, file_name, main, produce, render
from live import LiveFeed, Roster
from test_live import ACCOUNTS, write_roster

# 2026-11-02T09:00:00Z, the start of a window.
NINE = 1_793_610_000
NOW = NINE + WINDOW_SECONDS + 42


class FakeClientError(Exception):
    def __init__(self, code, status):
        super().__init__(code)
        self.response = {"Error": {"Code": code}, "ResponseMetadata": {"HTTPStatusCode": status}}


class FakeS3:
    def __init__(self, objects=None, fail_with=None):
        self.objects = dict(objects or {})
        self.calls = []
        self.fail_with = fail_with

    def put_object(self, **request):
        self.calls.append(request)
        if self.fail_with:
            raise self.fail_with
        key = request["Key"]
        if request.get("IfNoneMatch") == "*" and key in self.objects:
            raise FakeClientError("PreconditionFailed", 412)
        self.objects[key] = request["Body"]
        return {}


class BankFileProducerTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.roster_path = write_roster(self.directory.name)

    def feed(self, accounts=ACCOUNTS):
        path = self.roster_path if accounts is ACCOUNTS else write_roster(self.directory.name, accounts)
        return LiveFeed(Roster(path=path))

    def produce(self, s3, now=NOW, feed=None):
        return produce(S3Store("bank-files", s3), feed or self.feed(), now, log=lambda line: None)

    def lines(self, body):
        return body.decode("utf-8").split("\n")

    def test_names_the_window_by_its_utc_start(self):
        self.assertEqual(file_name(NINE), "transactions_2026-11-02T0900.csv")

    def test_the_same_window_gives_the_same_bytes(self):
        feed = self.feed()
        first = render(feed, feed.roster.current(), NINE)
        again = self.feed()
        self.assertEqual(render(again, again.roster.current(), NINE), first)

    def test_header_and_trailer_count_the_data_lines(self):
        feed = self.feed()
        lines = self.lines(render(feed, feed.roster.current(), NINE))
        self.assertEqual(lines[0], HEADER)
        self.assertEqual(lines[-1], "")
        data = lines[1:-2]
        self.assertGreater(len(data), 0)
        self.assertEqual(lines[-2], f"TRAILER,{len(data)}")
        for line in data:
            self.assertEqual(len(line.split(",")), 10)
            self.assertNotIn('"', line)

    def test_rows_are_the_feeds_transactions_for_the_windows_slots(self):
        feed = self.feed()
        lines = self.lines(render(feed, feed.roster.current(), NINE))[1:-2]
        live = LiveFeed(Roster(path=self.roster_path))
        roster = live.roster.current()
        items = [item for slot in range(NINE // 30, (NINE + WINDOW_SECONDS) // 30) for item in live.events(slot, roster)]
        self.assertEqual(len(lines), len(items))
        for line, item in zip(lines, items):
            row = line.split(",")
            self.assertTrue(row[0].startswith("SIM-"))
            self.assertEqual(row[0], item["bankTransactionId"])
            self.assertEqual(row[1:5], [item["clientId"], item["accountId"], item["legalEntityId"], item["type"]])
            self.assertEqual(Decimal(row[5]), Decimal(str(item["amount"])))
            self.assertRegex(row[5], r"^\d+\.\d{2}$")
            self.assertEqual(row[6:], [item["currency"], item["occurredAt"], item["status"], item["sourceUpdatedAt"]])

    def test_an_empty_roster_still_writes_a_valid_file(self):
        feed = self.feed(accounts=[])
        self.assertEqual(render(feed, feed.roster.current(), NINE), (HEADER + "\nTRAILER,0\n").encode("utf-8"))
        s3 = FakeS3()
        self.assertEqual(self.produce(s3, feed=feed), BACKFILL_WINDOWS + 1)

    def test_uploads_are_checksummed_and_never_overwrite(self):
        existing = {"inbound/transactions_2026-11-02T0900.csv": b"from the bank"}
        s3 = FakeS3(existing)
        self.produce(s3)
        self.assertEqual(s3.objects["inbound/transactions_2026-11-02T0900.csv"], b"from the bank")
        for call in s3.calls:
            self.assertEqual((call["Bucket"], call["ChecksumAlgorithm"], call["IfNoneMatch"]), ("bank-files", "SHA256", "*"))

    def test_fills_missing_windows_but_at_most_eight(self):
        s3 = FakeS3()
        self.assertEqual(self.produce(s3), BACKFILL_WINDOWS + 1)
        inbound = sorted(key for key in s3.objects if key.startswith("inbound/"))
        self.assertEqual(inbound[-1], "inbound/transactions_2026-11-02T0900.csv")
        self.assertEqual(inbound[0], "inbound/transactions_2026-11-02T0700.csv")
        # After a long pause only the newest nine windows are written.
        later = NOW + 20 * WINDOW_SECONDS
        self.assertEqual(self.produce(s3, now=later), BACKFILL_WINDOWS + 1)
        self.assertEqual(len([key for key in s3.objects if key.startswith("inbound/")]), 2 * (BACKFILL_WINDOWS + 1))

    def test_an_imported_window_is_not_sent_again(self):
        s3 = FakeS3()
        self.produce(s3)
        # The importer moves files out of inbound/; the ledger still knows they were sent.
        for key in [key for key in s3.objects if key.startswith("inbound/")]:
            del s3.objects[key]
        self.assertEqual(self.produce(s3), 0)
        self.assertEqual(self.produce(s3, now=NOW + WINDOW_SECONDS), 1)
        self.assertEqual([key for key in s3.objects if key.startswith("inbound/")],
                         ["inbound/transactions_2026-11-02T0915.csv"])

    def test_a_real_s3_failure_is_raised(self):
        with self.assertRaises(FakeClientError):
            self.produce(FakeS3(fail_with=FakeClientError("AccessDenied", 403)))


class CommandTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.out = Path(self.directory.name) / "bank"

    def run_main(self, argv, environment):
        output, errors = io.StringIO(), io.StringIO()
        with mock.patch.dict("os.environ", environment, clear=True), redirect_stdout(output), redirect_stderr(errors):
            code = main(argv, clock=lambda: NOW)
        return code, output.getvalue(), errors.getvalue()

    def test_out_dir_writes_inbound_files_once(self):
        environment = {"DEMO_ROSTER_FILE": write_roster(self.directory.name)}
        code, output, _ = self.run_main(["--once", "--out-dir", str(self.out)], environment)
        self.assertEqual(code, 0)
        files = sorted(path.name for path in (self.out / "inbound").iterdir())
        self.assertEqual(len(files), BACKFILL_WINDOWS + 1)
        self.assertEqual(files[-1], "transactions_2026-11-02T0900.csv")
        self.assertEqual(sorted(path.name for path in self.out.iterdir()), ["inbound", "produced"])
        for client, account in ((c, a) for a, c in ACCOUNTS):
            self.assertNotIn(client, output)
            self.assertNotIn(account, output)
        first = (self.out / "inbound" / files[-1]).read_bytes()
        code, output, _ = self.run_main(["--once", "--out-dir", str(self.out)], environment)
        self.assertEqual(code, 0)
        self.assertIn("0 file(s) written", output)
        self.assertEqual((self.out / "inbound" / files[-1]).read_bytes(), first)

    def test_directory_store_keeps_an_existing_file(self):
        store = DirectoryStore(self.out)
        self.assertTrue(store.put_if_absent("inbound/a.csv", b"first"))
        self.assertFalse(store.put_if_absent("inbound/a.csv", b"second"))
        self.assertEqual((self.out / "inbound" / "a.csv").read_bytes(), b"first")
        self.assertEqual(sorted(path.name for path in self.out.iterdir()), ["inbound"])

    def test_fails_without_a_destination_or_a_roster(self):
        self.assertEqual(self.run_main(["--once"], {})[0], 2)
        code, _, errors = self.run_main(["--once", "--out-dir", str(self.out)], {})
        self.assertEqual(code, 1)
        self.assertIn("RosterUnavailable", errors)


if __name__ == "__main__":
    unittest.main()

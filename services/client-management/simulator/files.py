"""Synthetic bank file producer: one CSV of the live feed's transactions per closed 15-minute window.

Each run writes the most recent closed window as inbound/transactions_<start>.csv, plus up to 8 earlier
windows it has not produced yet, so a short pause leaves no gap. The rows are LiveFeed.events, so the
bankTransactionIds are the same SIM-<slot>-<n> the HTTP feed serves and a window already imported over
HTTP is replayed, not duplicated. Nothing is ever overwritten.

The importer moves files out of inbound/, so the producer cannot tell from inbound/ alone whether a
window was sent. It keeps a ledger instead: produced/<name> (the file's SHA-256), created only if absent
and before the file, so a window is never sent twice. A failure between the two puts loses that window.
Run with --once from a scheduler; set BANK_FILES_BUCKET (and AWS_REGION), or pass --out-dir DIR.
"""

import argparse
import hashlib
import os
import sys
import tempfile
import time
from datetime import datetime, timezone
from pathlib import Path

from live import LiveFeed, roster_from_environment

WINDOW_SECONDS = 900
BACKFILL_WINDOWS = 8
HEADER = "bank_transaction_id,client_id,account_id,legal_entity_id,type,amount,currency,occurred_at,status,source_updated_at"
FIELDS = ("bankTransactionId", "clientId", "accountId", "legalEntityId", "type", "amount", "currency",
          "occurredAt", "status", "sourceUpdatedAt")
UNQUOTABLE = (",", '"', "\r", "\n")


def file_name(start):
    return "transactions_" + datetime.fromtimestamp(start, timezone.utc).strftime("%Y-%m-%dT%H%M") + ".csv"


def render(feed, roster, start):
    """File format v1: the fixed header, one line per transaction, then TRAILER,<count>. UTF-8, LF."""
    first, end = start // feed.tick, (start + WINDOW_SECONDS) // feed.tick
    lines = [HEADER]
    for slot in range(first, end):
        for event in feed.events(slot, roster):
            values = [f"{event['amount']:.2f}" if field == "amount" else str(event[field]) for field in FIELDS]
            # v1 has no quoting, so a value that would need it is a bug here, not something to escape.
            if any(mark in value for value in values for mark in UNQUOTABLE):
                raise ValueError(f"Unquotable value in {event['bankTransactionId']}")
            lines.append(",".join(values))
    lines.append(f"TRAILER,{len(lines) - 1}")
    return ("\n".join(lines) + "\n").encode("utf-8")


def precondition_failed(error):
    response = getattr(error, "response", None) or {}
    return (response.get("Error", {}).get("Code") == "PreconditionFailed"
            or response.get("ResponseMetadata", {}).get("HTTPStatusCode") == 412)


class S3Store:
    def __init__(self, bucket, client):
        self.bucket = bucket
        self.client = client

    def put_if_absent(self, key, body):
        try:
            self.client.put_object(Bucket=self.bucket, Key=key, Body=body, ChecksumAlgorithm="SHA256", IfNoneMatch="*")
        except Exception as error:
            if precondition_failed(error):
                return False
            raise
        return True


class DirectoryStore:
    """The same layout under a local directory, for local runs and the bootstrap scripts."""

    def __init__(self, root):
        self.root = Path(root)

    def put_if_absent(self, key, body):
        target = self.root / key
        target.parent.mkdir(parents=True, exist_ok=True)
        # Write beside the layout, then link into place: the importer never sees a partial file, and an
        # existing file is left alone.
        with tempfile.NamedTemporaryFile(dir=self.root, prefix=".partial-", delete=False) as handle:
            handle.write(body)
        try:
            os.link(handle.name, target)
        except FileExistsError:
            return False
        finally:
            os.unlink(handle.name)
        return True


def produce(store, feed, now, log=print):
    roster = feed.roster.current()
    latest = (int(now) // WINDOW_SECONDS - 1) * WINDOW_SECONDS
    written = 0
    for start in range(latest - BACKFILL_WINDOWS * WINDOW_SECONDS, latest + 1, WINDOW_SECONDS):
        name = file_name(start)
        body = render(feed, roster, start)
        records = body.count(b"\n") - 2
        if not store.put_if_absent("produced/" + name, hashlib.sha256(body).hexdigest().encode("ascii")):
            continue
        if store.put_if_absent("inbound/" + name, body):
            written += 1
            log(f"Wrote inbound/{name} ({records} records)")
        else:
            log(f"inbound/{name} already exists; left as it is")
    log(f"Done: {written} file(s) written")
    return written


def main(argv=None, clock=time.time):
    parser = argparse.ArgumentParser(description="Write the synthetic bank's transaction files.")
    parser.add_argument("--once", action="store_true", required=True,
                        help="produce the closed windows that are due, then exit (the only mode)")
    parser.add_argument("--out-dir", help="write DIR/inbound/ instead of the BANK_FILES_BUCKET bucket")
    args = parser.parse_args(argv)
    if args.out_dir:
        store = DirectoryStore(args.out_dir)
    elif os.environ.get("BANK_FILES_BUCKET"):
        import boto3
        store = S3Store(os.environ["BANK_FILES_BUCKET"], boto3.client("s3", region_name=os.environ.get("AWS_REGION")))
    else:
        print("Set BANK_FILES_BUCKET or pass --out-dir", file=sys.stderr)
        return 2
    try:
        produce(store, LiveFeed(roster_from_environment()), clock())
    except Exception as error:
        # Type and S3 error code only: messages can carry record values.
        code = (getattr(error, "response", None) or {}).get("Error", {}).get("Code")
        print(f"Bank file production failed: {type(error).__name__}" + (f" ({code})" if code else ""), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

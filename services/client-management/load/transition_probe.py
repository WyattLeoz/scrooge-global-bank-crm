"""Record HTTP availability during a controlled shutdown or dependency drill."""

import argparse
import csv
import os
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", required=True)
    parser.add_argument("--seconds", type=int, default=60)
    parser.add_argument("--interval-ms", type=int, default=200)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.seconds < 1 or args.interval_ms < 1:
        parser.error("seconds and interval-ms must be positive")

    bearer = os.environ.get("LOAD_BEARER_TOKEN")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    deadline = time.monotonic() + args.seconds
    with args.output.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.writer(handle)
        writer.writerow(("timestampUtc", "status", "durationMs"))
        while time.monotonic() < deadline:
            headers = {"Authorization": "Bearer " + bearer} if bearer else {}
            request = urllib.request.Request(args.url, headers=headers)
            started = time.monotonic()
            try:
                with urllib.request.urlopen(request, timeout=5) as response:
                    status = response.status
            except urllib.error.HTTPError as error:
                status = error.code
            except (urllib.error.URLError, TimeoutError):
                status = 0  # No HTTP response.
            writer.writerow((datetime.now(timezone.utc).isoformat(), status,
                             round((time.monotonic() - started) * 1000, 2)))
            handle.flush()
            time.sleep(args.interval_ms / 1000)
    print(f"Wrote availability samples to {args.output}")


if __name__ == "__main__":
    main()

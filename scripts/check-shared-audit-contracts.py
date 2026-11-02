#!/usr/bin/env python3
"""Check producer audit fixtures against User Management's canonical fixtures.

This repository-level check deliberately lives outside every service test suite. Client
and User Management therefore remain independently testable, while CI still detects
contract drift between audit producers and the service that owns audit ingestion.
"""

from pathlib import Path
import sys


ROOT = Path(__file__).resolve().parents[1]
OWNER_FIXTURES = ROOT / "services/user-management/src/test/resources/contracts/audit"
PRODUCER_FIXTURES = {
    "account-created.json": ROOT / "services/client-management/src/test/resources/contracts/audit/legacy-account/account-created.json",
    "client-updated.json": ROOT / "services/client-management/src/test/resources/contracts/audit/client-updated.json",
    "consolidated-account-created.json": ROOT
    / "services/client-management/src/test/resources/contracts/audit/consolidated-account-created.json",
    "import-run-partially-successful.json": ROOT
    / "services/client-management/src/test/resources/contracts/audit/import-run-partially-successful.json",
}


def main() -> int:
    mismatches: list[str] = []
    for fixture_name, producer_path in PRODUCER_FIXTURES.items():
        owner_path = OWNER_FIXTURES / fixture_name
        if not producer_path.is_file():
            mismatches.append(f"missing producer fixture: {producer_path.relative_to(ROOT)}")
            continue
        if not owner_path.is_file():
            mismatches.append(f"missing owner fixture: {owner_path.relative_to(ROOT)}")
            continue
        if producer_path.read_bytes() != owner_path.read_bytes():
            mismatches.append(
                f"contract drift: {producer_path.relative_to(ROOT)} differs from "
                f"{owner_path.relative_to(ROOT)}"
            )

    if mismatches:
        print("Shared audit contract check failed:", file=sys.stderr)
        for mismatch in mismatches:
            print(f"- {mismatch}", file=sys.stderr)
        return 1

    print(f"Shared audit contract fixtures match ({len(PRODUCER_FIXTURES)} fixtures).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

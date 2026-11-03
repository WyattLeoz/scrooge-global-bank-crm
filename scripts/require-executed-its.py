#!/usr/bin/env python3
"""Fail when a Failsafe report directory shows no executed integration test.

Testcontainers tests skip themselves when Docker is missing, which would otherwise let a
CI run go green without touching a real database.

Usage: scripts/require-executed-its.py <failsafe-reports-dir>
"""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def main(argv):
    reports = list(Path(argv[0] if argv else "target/failsafe-reports").glob("TEST-*.xml"))
    executed = sum(int(root.attrib.get("tests", 0)) - int(root.attrib.get("skipped", 0))
                   # Maven's own failsafe reports from this build, never outside input.
                   # nosemgrep: python.lang.security.use-defused-xml-parse.use-defused-xml-parse
                   for root in (ET.parse(path).getroot() for path in reports))
    print(f"Executed integration tests: {executed}")
    if executed == 0:
        print("No integration tests ran; is Docker available?")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

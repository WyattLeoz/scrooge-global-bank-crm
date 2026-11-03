import re
import unittest
from pathlib import Path

from lake_exporter import server

SPEC = Path(__file__).resolve().parent.parent / "openapi" / "lake-agent-v1.yaml"


def documented():
    """(method, path) for each operation in the OpenAPI file, read by its layout: paths at two spaces, methods at four."""
    found, path = set(), None
    for line in SPEC.read_text().splitlines():
        if line.startswith("components:"):
            break
        if match := re.fullmatch(r"  (/\S*):", line):
            path = match.group(1)
        elif path and (match := re.fullmatch(r"    (get|post|put|patch|delete):", line)):
            found.add((match.group(1).upper(), path))
    return found


def served():
    """(method, path) for each route the server's docstring lists, which is where routes are announced."""
    routes = set()
    for method, path in re.findall(r"^  (GET|POST)\s+/api/v1/lake(/\S+?)(?:\?\S*)?\s", server.__doc__, re.M):
        routes.add((method, re.sub(r"\{\w+\}", "{}", path)))
    return routes


class TheOpenApiFileDescribesEveryRoute(unittest.TestCase):

    def test_each_route_the_server_serves_is_in_the_file_and_nothing_else(self):
        self.assertEqual({(m, re.sub(r"\{\w+\}", "{}", p)) for m, p in documented()}, served())
        self.assertEqual(len(served()), 10)


if __name__ == "__main__":
    unittest.main()

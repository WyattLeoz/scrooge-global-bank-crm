"""The architecture pages: every relative link and image resolves, including #heading anchors."""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import doc_links  # noqa: E402


class DocLinksTest(unittest.TestCase):
    def test_relative_links_and_images_resolve(self):
        self.assertEqual(doc_links.problems(), [])

    def test_anchors_follow_github_heading_ids(self):
        page = doc_links.ROOT / "docs/architecture/solution-view.md"
        found = doc_links.anchors(page)
        self.assertIn("s0a-every-api-call", found)
        self.assertIn("dev-compared-with-production", found)


if __name__ == "__main__":
    unittest.main()

"""The sequence diagrams: every cited file and symbol exists, each diagram has its code table and its rendering."""
import re
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import sequences  # noqa: E402


class SequencesTest(unittest.TestCase):
    def test_every_code_reference_exists(self):
        self.assertEqual(sequences.problems(), [])

    def test_there_are_diagrams_on_every_feature_page(self):
        pages = {diagram.page.name for diagram in sequences.diagrams()}
        for number in range(1, 7):
            self.assertTrue(any(name.startswith(f"feature-{number}-") for name in pages), number)

    def test_each_diagram_is_followed_by_its_code_entry_points(self):
        for page in sequences.pages():
            text = page.read_text()
            for match in re.finditer(r"```mermaid\n%% id: ([a-z0-9-]+)\n.*?```", text, flags=re.S):
                after = text[match.end():]
                stop = re.search(r"^(#{1,3} |```mermaid)", after, flags=re.M)
                section = after[:stop.start()] if stop else after
                with self.subTest(diagram=match.group(1)):
                    self.assertRegex(section, r"(?m)^\|.*`[^`]+/[^`]+`")

    def test_each_diagram_has_its_rendering(self):
        for diagram in sequences.diagrams():
            for suffix in (".svg", ".png"):
                self.assertTrue((sequences.OUT / f"{diagram.id}{suffix}").is_file(),
                                f"run python3 scripts/diagrams/sequences.py --render ({diagram.id}{suffix})")


if __name__ == "__main__":
    unittest.main()

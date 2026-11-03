"""The sequence diagrams: every cited file and symbol exists, each diagram has its Excalidraw source, a current
SVG and PNG, and a table that explains each of its steps."""
import hashlib
import json
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import sequences  # noqa: E402


def scene(steps):
    elements = []
    for n in steps:
        elements.append({"id": f"badge-{n}", "type": "ellipse", "isDeleted": False})
        elements.append({"id": f"number-{n}", "type": "text", "text": str(n), "containerId": f"badge-{n}", "isDeleted": False})
    elements.append({"id": "label", "type": "text", "text": "7", "containerId": None, "isDeleted": False})
    return json.dumps({"type": "excalidraw", "version": 2, "elements": elements, "appState": {}, "files": {}})


def png_with(digest):
    return b"\x89PNG\r\n\x1a\n" + b"excalidraw-sha256\0" + digest.encode()


class SequencesTest(unittest.TestCase):
    def test_every_code_reference_exists(self):
        self.assertEqual(sequences.problems(), [])

    def test_there_are_diagrams_on_every_feature_page(self):
        pages = {diagram.page.name for diagram in sequences.diagrams()}
        for number in range(1, 7):
            self.assertTrue(any(name.startswith(f"feature-{number}-") for name in pages), number)

    def test_each_architecture_diagram_is_followed_by_its_code_entry_points(self):
        for diagram in sequences.diagrams():
            if not diagram.page.is_relative_to(sequences.DOCS):
                continue
            after = diagram.page.read_text()[diagram.end:]
            stop = re.search(r"^(#{1,3} |\[?!\[[^\]]*\]\([^)]*/sequences/)", after, flags=re.M)
            section = after[:stop.start()] if stop else after
            with self.subTest(diagram=diagram.id):
                self.assertRegex(section, r"(?m)^\|.*`[^`]+/[^`]+`")

    def test_each_diagram_has_its_source_and_both_exports(self):
        for diagram in sequences.diagrams():
            for suffix in (".excalidraw", ".svg", ".png"):
                self.assertTrue((sequences.OUT / f"{diagram.id}{suffix}").is_file(), f"{diagram.id}{suffix}")

    def test_the_issue_diagrams_have_current_exports(self):
        sources = sorted(sequences.ISSUE_OUT.glob("*.excalidraw"))
        self.assertTrue(sources)
        for source in sources:
            self.assertEqual(sequences._export_problems(source, source.name), [])

    def test_no_mermaid_sequence_diagram_is_left(self):
        for page in sequences.pages():
            self.assertNotRegex(page.read_text(), r"```mermaid\n\s*(%%[^\n]*\n\s*)*sequenceDiagram", page.name)

    @unittest.skipUnless(shutil.which("node") and (sequences.TOOLS / "node_modules").is_dir(),
                         "needs Node.js and `npm ci` in scripts/diagrams/excalidraw")
    def test_exports_are_what_their_sources_render_to(self):
        for folder in (sequences.OUT, sequences.ISSUE_OUT):
            result = subprocess.run(["node", "export.mjs", str(folder), "--check"], cwd=sequences.TOOLS,
                                    capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr + "\nrun python3 scripts/diagrams/sequences.py --render")


class PictureCheckTest(unittest.TestCase):
    """The checks themselves, on diagrams made up in a scratch folder."""

    def setUp(self):
        self.folder = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.folder)
        patcher = mock.patch.object(sequences, "OUT", self.folder)
        patcher.start()
        self.addCleanup(patcher.stop)
        self.page = self.folder / "page.md"

    def draw(self, steps=(1, 2, 3), table="| 1–3 | all | `scripts/diagrams/sequences.py` |"):
        source = self.folder / "demo.excalidraw"
        source.write_text(scene(steps))
        digest = hashlib.sha256(source.read_bytes()).hexdigest()
        (self.folder / "demo.svg").write_text(f'<svg><!-- excalidraw-sha256: {digest} --></svg>')
        (self.folder / "demo.png").write_bytes(png_with(digest))
        self.page.write_text(f"![Demo](demo.png)\n\n| Step | What | Code |\n|---|---|---|\n{table}\n")
        return sequences.Diagram("demo", self.page, "Demo", "demo.png", len("![Demo](demo.png)"))

    def check(self, diagram, in_docs=True):
        with mock.patch.object(sequences, "DOCS", self.folder if in_docs else sequences.DOCS):
            return sequences._picture_problems(diagram)

    def test_a_current_numbered_picture_with_its_table_passes(self):
        self.assertEqual(self.check(self.draw()), [])

    def test_a_source_edited_after_export_is_stale(self):
        diagram = self.draw()
        (self.folder / "demo.excalidraw").write_text(scene((1, 2, 3, 4)))
        problems = self.check(diagram)
        self.assertTrue(any("demo.svg was not exported" in text for text in problems), problems)
        self.assertTrue(any("demo.png was not exported" in text for text in problems), problems)

    def test_a_missing_export_is_reported(self):
        diagram = self.draw()
        (self.folder / "demo.png").unlink()
        self.assertTrue(any("demo.png is missing" in text for text in self.check(diagram)))

    def test_steps_must_be_numbered_from_one_without_gaps(self):
        problems = self.check(self.draw(steps=(1, 3), table="| 1 | a | `scripts/diagrams/sequences.py` |\n| 3 | b | `scripts/diagrams/sequences.py` |"))
        self.assertTrue(any("not numbered 1 to 2" in text for text in problems), problems)

    def test_the_table_must_explain_every_step_and_only_those(self):
        problems = self.check(self.draw(table="| 1 | a | `scripts/diagrams/sequences.py` |\n| 3–4 | b | `scripts/diagrams/sequences.py` |"))
        self.assertTrue(any("does not explain step [2]" in text for text in problems), problems)
        self.assertTrue(any("names step [4]" in text for text in problems), problems)

    def test_a_picture_without_a_source_is_reported(self):
        diagram = self.draw()
        (self.folder / "demo.excalidraw").unlink()
        self.assertTrue(any("no source" in text for text in self.check(diagram)))


if __name__ == "__main__":
    unittest.main()

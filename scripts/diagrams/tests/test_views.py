"""D1–D10: each detail view names real resources, keeps D0's switches, and its numbers match its sequence diagram."""
import re
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import feature_views  # noqa: E402
import solution_model  # noqa: E402
import system_views  # noqa: E402
from diagram import Group, Node, effective_gate, outside_parent, overlapping_nodes, resolve, to_drawio  # noqa: E402
from terraform_refs import ROOT, TERRAFORM, problems  # noqa: E402

DIAGRAMS = ROOT / "docs/architecture/diagrams"
FEATURES = ROOT / "docs/architecture/features"
WORKFLOWS = ROOT / ".github/workflows"
ALL_PULL_REQUESTS = {solution_model.RESILIENCE, solution_model.NOTETAKER, solution_model.CASE_DESK,
                     solution_model.LAKE, solution_model.SECURITY_X}


def canvases():
    return [make() for make in feature_views.ALL + system_views.ALL]


def today(canvas):
    return resolve(canvas.model(), solution_model.MERGED)


def step_numbers(label: str) -> set[int]:
    """Numbers written on an arrow: "2 · 12 · 15", "7 – 9 · 11"."""
    found = set()
    text = re.sub(r"<[^>]+>", " ", label)
    for start, end in re.findall(r"(\d+)\s*–\s*(\d+)", text):
        found |= set(range(int(start), int(end) + 1))
    text = re.sub(r"\d+\s*–\s*\d+", " ", text)
    for part in re.split(r"·", text):
        part = part.strip()
        if re.fullmatch(r"\d+", part.split(" ")[0] if part else ""):
            found.add(int(part.split(" ")[0]))
    return found


def mermaid_messages(page: Path, diagram_id: str) -> int:
    """How many numbered messages the page's sequence diagram ``diagram_id`` has."""
    text = page.read_text()
    blocks = re.findall(r"```mermaid\n(.*?)```", text, flags=re.S)
    for block in blocks:
        if re.search(rf"^%% id: {re.escape(diagram_id)}\s*$", block, flags=re.M):
            return sum(1 for line in block.splitlines()
                       if re.match(r"^\s*[^%\s][^:]*?(-->>|->>|--\)|-\)|--x|-x|-->|->)[^:]*:", line)
                       and not re.match(r"^\s*(Note|note)\b", line))
    raise AssertionError(f"{page.name} has no sequence diagram {diagram_id}")


class ViewsTest(unittest.TestCase):
    def test_every_element_exists_in_terraform_or_is_marked_external(self):
        for canvas in canvases():
            with self.subTest(view=canvas.name):
                self.assertEqual(problems(today(canvas)), [])

    def test_planned_elements_exist_once_their_pull_request_merges_or_are_named_as_planned(self):
        for canvas in canvases():
            for item in canvas.items:
                if item.planned_in_pr:
                    self.assertIn(item.planned_in_pr, ALL_PULL_REQUESTS, item.id)

    def test_ids_are_unique_and_parents_come_first(self):
        for canvas in canvases():
            seen = set()
            for item in canvas.items:
                self.assertNotIn(item.id, seen, f"{canvas.name}: {item.id}")
                if item.parent:
                    self.assertIn(item.parent, seen, f"{canvas.name}: {item.id} is listed before its parent")
                seen.add(item.id)

    def test_every_element_sits_inside_its_group_and_no_icons_overlap(self):
        for canvas in canvases():
            with self.subTest(view=canvas.name):
                for merged in (solution_model.MERGED, ALL_PULL_REQUESTS):
                    model = resolve(canvas.model(), merged)
                    self.assertEqual(outside_parent(model), [])
                    self.assertEqual(overlapping_nodes(model), [])

    def test_reused_elements_keep_their_terraform_references_and_switch(self):
        d0 = solution_model.build()
        d0_by_id = d0.by_id()
        for canvas in canvases():
            by_id = canvas.model().by_id()
            for view_id, d0_id in canvas.reused.items():
                with self.subTest(view=canvas.name, element=view_id):
                    original, placed = d0_by_id[d0_id], by_id[view_id]
                    self.assertEqual(placed.tf, original.tf)
                    self.assertEqual(placed.external, original.external)
                    self.assertEqual(effective_gate(placed, by_id), effective_gate(original, d0_by_id))

    def test_switches_are_terraform_variables(self):
        variables = (TERRAFORM / "environments/dev/variables.tf").read_text()
        for canvas in canvases():
            for item in canvas.items:
                if item.gate:
                    self.assertRegex(variables, rf'variable "{item.gate}"')
                    self.assertIsInstance(item, Group)
                    self.assertIn(item.gate, item.label)

    def test_arrow_numbers_are_the_steps_of_the_main_sequence_diagram(self):
        for canvas in (make() for make in feature_views.ALL):
            with self.subTest(view=canvas.name):
                page = FEATURES / canvas.page
                self.assertTrue(page.exists(), page)
                self.assertEqual(canvas.step_count, sum(mermaid_messages(page, name) for name in canvas.sequences))
                on_arrows = set().union(*(step_numbers(edge.label) for edge in canvas.edges))
                self.assertLessEqual(on_arrows, set(range(1, canvas.step_count + 1)))
                missing = set(range(1, canvas.step_count + 1)) - on_arrows
                notes = canvas.model().by_id()["steps_notes"].label
                replies = re.search(r"Replies ([\d, and]+) return", notes)
                said = {int(n) for n in re.findall(r"\d+", replies.group(1))} if replies else set()
                self.assertEqual(missing, said, "steps not on an arrow must be named as replies in the notes")

    def test_pages_show_their_view(self):
        for canvas in (make() for make in feature_views.ALL):
            self.assertIn(f"../diagrams/{canvas.name}.png", (FEATURES / canvas.page).read_text())

    def test_pipeline_jobs_are_the_workflow_jobs(self):
        def jobs(workflow: str) -> set[str]:
            text = (WORKFLOWS / workflow).read_text()
            section = text[text.index("\njobs:\n"):]
            return set(re.findall(r"^  ([a-z0-9-]+):\s*$", section, flags=re.M))

        canvas = system_views.d7()
        boxes = {item.id for item in canvas.items if isinstance(item, Group) and item.kind == "job"}
        ci = {item.id for item in canvas.items if isinstance(item, Group) and item.kind == "job"
              and item.tf == (solution_model.CI,)}
        self.assertEqual(ci, jobs("ci.yml"))
        self.assertEqual(boxes - ci, jobs("cd.yml"))

    def test_resilience_view_shows_one_region(self):
        labels = " ".join(item.label for item in today(system_views.d8()).items)
        self.assertNotIn("ap-southeast-2", labels)
        self.assertIn("Not recoverable in this account", labels)

    def test_committed_drawio_files_are_generated_from_the_model(self):
        for canvas in canvases():
            with self.subTest(view=canvas.name):
                committed = (DIAGRAMS / f"{canvas.name}.drawio").read_text()
                self.assertEqual(committed, to_drawio(today(canvas), canvas.title.split(" · ")[0]))
                for suffix in (".png", ".svg"):
                    self.assertTrue((DIAGRAMS / f"{canvas.name}{suffix}").exists())

    def test_no_account_ids(self):
        for canvas in canvases():
            self.assertNotRegex(to_drawio(canvas.model()), r"\b\d{12}\b")


if __name__ == "__main__":
    unittest.main()

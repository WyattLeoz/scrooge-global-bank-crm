"""D0, the solution view: every element exists, gates and planned changes are drawn honestly, nothing overlaps."""
import re
import sys
import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import feature_views  # noqa: E402
import solution_model  # noqa: E402
import system_views  # noqa: E402
from diagram import Group, Node, effective_gate, outside_parent, overlapping_nodes, resolve, to_drawio  # noqa: E402
from terraform_refs import TERRAFORM, problems  # noqa: E402

PULL_REQUESTS = {solution_model.RESILIENCE, solution_model.NOTETAKER, solution_model.CASE_DESK,
                 solution_model.LAKE, solution_model.SECURITY_X}


def today():
    return resolve(solution_model.build(), solution_model.MERGED)


def everything_merged():
    return resolve(solution_model.build(), PULL_REQUESTS)


class SolutionViewTest(unittest.TestCase):
    def test_every_element_exists_in_terraform_or_is_marked_external(self):
        self.assertEqual(problems(today()), [])

    def test_ids_are_unique_and_parents_come_first(self):
        seen = set()
        for item in solution_model.build().items:
            self.assertNotIn(item.id, seen)
            if item.parent:
                self.assertIn(item.parent, seen, f"{item.id} is listed before its parent")
            seen.add(item.id)

    def test_every_element_sits_inside_its_group(self):
        self.assertEqual(outside_parent(today()), [])

    def test_no_two_icons_overlap(self):
        self.assertEqual(overlapping_nodes(today()), [])

    def test_every_switch_is_a_terraform_variable(self):
        variables = (TERRAFORM / "environments/dev/variables.tf").read_text()
        model = today()
        gates = {item.gate for item in model.items if item.gate}
        self.assertTrue(gates)
        for gate in gates:
            self.assertRegex(variables, rf'variable "{gate}"')

    def test_gated_frames_are_dashed_and_named_after_their_switch(self):
        model = today()
        frames = [item for item in model.items if isinstance(item, Group) and item.gate]
        self.assertTrue(frames)
        for frame in frames:
            self.assertEqual(frame.kind, "gate")
            self.assertIn(frame.gate, frame.label)
        root = ET.fromstring(to_drawio(model))
        styles = {cell.get("id"): cell.get("style") for cell in root.iter("mxCell")}
        for frame in frames:
            self.assertIn("dashed=1", styles[frame.id])

    def test_arrows_to_switched_off_parts_are_faded(self):
        model = today()
        by_id = model.by_id()
        root = ET.fromstring(to_drawio(model))
        styles = {cell.get("id"): cell.get("style") for cell in root.iter("mxCell")}
        for edge in model.edges:
            gated = edge.gate or effective_gate(by_id[edge.source], by_id) or effective_gate(by_id[edge.target], by_id)
            self.assertEqual("opacity=50" in styles[edge.id], bool(gated), edge.id)

    def test_known_switches_gate_what_terraform_gates(self):
        by_id = today().by_id()
        expected = {"lake_agent": "enable_lake", "lake_export": "enable_lake", "s3_tables": "enable_lake",
                    "gmail": "enable_case_gmail", "calendar": "enable_case_gmail",
                    "case_intake": "enable_case_gmail", "simulator": "enable_transaction_simulator"}
        for item_id, gate in expected.items():
            self.assertEqual(effective_gate(by_id[item_id], by_id), gate, item_id)
        for always_on in ("bank_files", "transaction_import", "documents", "document_reader", "sign_in_events",
                          "vexa", "notetaker_transcription", "meet", "client_erasure", "bedrock_endpoint"):
            self.assertIsNone(effective_gate(by_id[always_on], by_id), always_on)

    def test_corrections_to_the_original_are_in(self):
        ids = today().by_id()
        for present in ("document_reader", "document_reads", "transaction_import", "bank_files", "simulator",
                        "s3_endpoint", "pre_token", "sign_in_events", "lake_agent", "s3_tables", "glue", "athena",
                        "vexa", "transcribe", "meet", "audit_ingestion", "sec_kms", "sec_secrets", "oidc"):
            self.assertIn(present, ids)
        labels = " ".join(item.label for item in today().items if isinstance(item, Node))
        for gone in ("Route 53", "ACM</b>", "Textract", "Meeting Copilot", "Zoom", "Notifier", "CloudFormation",
                     "Semgrep"):
            self.assertNotIn(gone, labels)
        self.assertIn("No Route 53 or ACM", today().by_id()["sec_note"].label)
        self.assertIn("emails alarm_email, if set", labels)
        self.assertIn("caches transaction pages", labels)
        self.assertIn("autoscaled", labels)
        self.assertIn("scrooge-crm-dev-events", labels)
        self.assertIn("services: VPC endpoint", today().by_id()["bedrock_label"].label)

    def test_every_pull_request_the_model_names_is_merged(self):
        self.assertEqual(solution_model.MERGED, PULL_REQUESTS)

    def test_no_copy_to_another_region_is_drawn(self):
        # The account's service control policy allows only ap-southeast-1 (docs/cloud/disaster-recovery.md).
        for model in [today()] + [resolve(make().model(), solution_model.MERGED)
                                  for make in system_views.ALL + feature_views.ALL]:
            text = to_drawio(model)
            self.assertNotIn("ap-southeast-2", text)
            self.assertNotRegex(text, r"(?i)waf log")

    def test_the_notetaker_is_drawn_on_by_default_and_called_a_preview(self):
        ids = today().by_id()
        self.assertIsNone(ids["ecs_notetaker"].gate)
        self.assertIn("preview", ids["ecs_notetaker"].label)
        self.assertIn("preview", ids["google_meet_switch"].label)

    def test_merging_a_pull_request_is_a_flag_flip(self):
        merged = everything_merged()
        ids = merged.by_id()
        for planned in ("bedrock_endpoint", "backup", "case_intake", "budget", "dashboard"):
            self.assertIn(planned, ids)
        for removed in ("notifications", "engagement_models"):
            self.assertNotIn(removed, ids)
        self.assertIsNone(ids["ecs_notetaker"].gate)
        self.assertIsNone(ids["google_meet_switch"].gate)
        self.assertIn("autoscaled", ids["aurora_reader"].label)
        edges = {edge.id for edge in merged.edges}
        self.assertIn("e_bedrock_endpoint", edges)
        self.assertNotIn("e_bedrock", edges)

    def test_every_planned_change_names_a_known_pull_request(self):
        model = solution_model.build()
        for element in [*model.items, *model.edges]:
            for pr in (element.planned_in_pr, element.removed_in_pr, getattr(element, "gate_removed_in_pr", None),
                       *getattr(element, "label_after", {}).keys()):
                if pr:
                    self.assertIn(pr, PULL_REQUESTS, element.id)

    def test_the_preview_draws_planned_parts_in_the_planned_style(self):
        preview = resolve(solution_model.build(), (), show_planned=True)
        root = ET.fromstring(to_drawio(preview))
        cells = {cell.get("id"): cell for cell in root.iter("mxCell")}
        self.assertIn("dashPattern=2 3", cells["backup"].get("style"))
        self.assertIn(f"planned · {solution_model.RESILIENCE}", cells["backup"].get("value"))

    def test_the_committed_drawing_matches_the_model(self):
        committed = Path(__file__).resolve().parents[3] / "docs/architecture/diagrams/d0-solution-view.drawio"
        self.assertEqual(committed.read_text(), to_drawio(today(), "D0 Solution view"),
                         "run python3 scripts/diagrams/generate.py --export")

    def test_no_account_ids_or_secrets_in_the_model(self):
        source = (Path(solution_model.__file__)).read_text()
        self.assertIsNone(re.search(r"\b\d{12}\b", source))


class ElementTableTest(unittest.TestCase):
    def test_solution_view_lists_every_element_with_its_terraform(self):
        import generate

        page = generate.SOLUTION_VIEW.read_text()
        start = page.index(generate.TABLE_START) + len(generate.TABLE_START)
        self.assertEqual(page[start:page.index(generate.TABLE_END)].strip(), generate.terraform_table(),
                         "run python3 scripts/diagrams/generate.py")


if __name__ == "__main__":
    unittest.main()

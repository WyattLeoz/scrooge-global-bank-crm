"""The generator against the original diagram's content: same look, and the reference check catches drift."""
import sys
import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import legacy_model  # noqa: E402
from diagram import to_drawio  # noqa: E402
from style import IMAGES  # noqa: E402
from terraform_refs import problems, reference_exists  # noqa: E402


class ReferenceCheckTest(unittest.TestCase):
    def test_existing_resources_modules_and_files_are_found(self):
        self.assertTrue(reference_exists("modules/aurora/aws_rds_cluster_instance.reader"))
        self.assertTrue(reference_exists("environments/dev/module.document_queue"))
        self.assertTrue(reference_exists("file:.github/workflows/ci.yml"))

    def test_missing_resources_directories_and_files_are_not(self):
        self.assertFalse(reference_exists("modules/aurora/aws_rds_cluster_instance.replica"))
        self.assertFalse(reference_exists("modules/nowhere/aws_s3_bucket.main"))
        self.assertFalse(reference_exists("file:no/such/file"))

    def test_the_original_diagram_fails_the_check(self):
        # The original predates today's system; the check must say which elements no longer exist.
        found = "\n".join(problems(legacy_model.build()))
        for gone in ("route53", "textract", "notifier", "copilot", "docver", "l10d", "acm", "endpoint", "tf_cfn"):
            self.assertRegex(found, rf"(?m)^{gone}: ", gone)
        for still_there in ("cloudfront", "cognito", "aurora", "reader", "bus", "dynamo", "guardduty"):
            self.assertNotRegex(found, rf"(?m)^{still_there}: ", still_there)


class OriginalLookTest(unittest.TestCase):
    def test_logos_come_from_the_original_file(self):
        for name in ("github", "github_actions", "trivy", "terraform", "gmail", "google_calendar", "zoom"):
            self.assertTrue(IMAGES[name].startswith("data:image/"), name)

    def test_the_original_content_writes_a_well_formed_file(self):
        model = legacy_model.build()
        root = ET.fromstring(to_drawio(model, "original"))
        ids = [cell.get("id") for cell in root.iter("mxCell")]
        self.assertEqual(len(ids), len(set(ids)))
        self.assertEqual(len(ids), 2 + len(model.items) + len(model.edges))


if __name__ == "__main__":
    unittest.main()

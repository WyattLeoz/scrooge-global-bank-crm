import importlib.util
import io
import json
import os
from pathlib import Path
import unittest
from contextlib import ExitStack
from unittest.mock import MagicMock, patch

from botocore.exceptions import ClientError

spec = importlib.util.spec_from_file_location("published_environment", Path(__file__).parents[1] / "environment.py")
environment = importlib.util.module_from_spec(spec)
spec.loader.exec_module(environment)
publication = environment.published_release


def artifacts():
    return dict(images={name: "a" * 40 for name in (*environment.IMPLEMENTED, "lake-exporter")},
                migrations={name: "b" * 40 for name in environment.IMPLEMENTED},
                tools="c" * 40, simulator="d" * 40, frontend="e" * 40)


def manifest(number=2):
    return dict(version=1, revision="f" * 40, run_number=number, artifacts=artifacts())


class PublishedManifestTests(unittest.TestCase):
    def setUp(self):
        # PR runs supply refs such as 100/merge; manifest fixtures model a deployable branch.
        environment_patch = patch.dict(os.environ, {"GITHUB_REF_NAME": "main", "GITHUB_RUN_NUMBER": "2"})
        environment_patch.start()
        self.addCleanup(environment_patch.stop)

    def error(self, code):
        return ClientError({"Error": {"Code": code}}, "GetObject")

    def test_only_missing_manifest_allows_legacy_fallback(self):
        s3 = MagicMock()
        s3.get_object.side_effect = self.error("NoSuchKey")
        self.assertIsNone(publication.latest(s3))
        s3.get_object.side_effect = self.error("AccessDenied")
        with self.assertRaises(ClientError):
            publication.latest(s3)

    def test_latest_keeps_independent_artifact_revisions(self):
        s3 = MagicMock()
        s3.get_object.return_value = {"Body": io.BytesIO(json.dumps(manifest()).encode())}
        self.assertEqual(publication.latest(s3), manifest())

    def test_invalid_manifest_does_not_fall_back_to_another_release(self):
        s3 = MagicMock()
        bad = manifest()
        bad["artifacts"]["images"]["client-management"] = "latest"
        s3.get_object.return_value = {"Body": io.BytesIO(json.dumps(bad).encode())}
        with self.assertRaises(ValueError):
            publication.latest(s3)

    def test_successful_publication_records_mapping_not_new_images(self):
        s3 = MagicMock()
        with patch.dict(os.environ, {"GITHUB_RUN_NUMBER": "3", "GITHUB_REF_NAME": "main"}), \
                patch.object(publication, "latest", return_value=None):
            self.assertTrue(publication.record(s3, "f" * 40, artifacts()))
        call = s3.put_object.call_args.kwargs
        self.assertEqual(call["Key"], "releases/main/latest.json")
        self.assertEqual(json.loads(call["Body"])["artifacts"], artifacts())

    def test_old_rerun_cannot_overwrite_newer_candidate(self):
        s3 = MagicMock()
        with patch.dict(os.environ, {"GITHUB_RUN_NUMBER": "1"}), \
                patch.object(publication, "latest", return_value=manifest(2)):
            self.assertFalse(publication.record(s3, "a" * 40, artifacts()))
        s3.put_object.assert_not_called()

    def test_identical_rerun_does_not_create_another_s3_version(self):
        s3 = MagicMock()
        with patch.dict(os.environ, {"GITHUB_RUN_NUMBER": "2"}), \
                patch.object(publication, "latest", return_value=manifest(2)):
            self.assertFalse(publication.record(s3, "f" * 40, artifacts()))
        s3.put_object.assert_not_called()

    def test_test_branch_has_its_own_candidate(self):
        with patch.dict(os.environ, {"GITHUB_REF_NAME": "test/terraform-test"}):
            self.assertEqual(publication.key(), "releases/test/terraform-test/latest.json")

    def test_pull_request_refs_cannot_publish_releases(self):
        with patch.dict(os.environ, {"GITHUB_REF_NAME": "100/merge"}):
            with self.assertRaisesRegex(ValueError, "main or test/terraform-test"):
                publication.key()


class ResumeLatestTests(unittest.TestCase):
    saved = dict(artifacts(), gmail=True, lake=True, transaction_simulator=True,
                 outreach_sync=True, legal_entity="sg", core_banking_url="https://bank.example.test")

    def run_resume(self, latest, failure=None):
        events = []
        session, ssm, ecs = MagicMock(), MagicMock(), MagicMock()
        deployment = dict(cluster="dev", services=[], migration_tasks={"client": "migrate"},
                          bootstrap_root_task="bootstrap", website="https://example.test")
        with ExitStack() as stack:
            stack.enter_context(patch.object(publication, "latest", return_value=latest))
            preflight = stack.enter_context(patch.object(environment, "check_release_artifacts"))
            stack.enter_context(patch.object(environment, "apply", side_effect=lambda v: events.append(("apply", dict(v)))))
            stack.enter_context(patch.object(environment, "terraform", return_value=json.dumps(deployment)))
            def task(ecs, deployment, name):
                events.append(("task", name))
                if name == "migrate" and failure:
                    raise RuntimeError("migration failed")
                return name
            stack.enter_context(patch.object(environment, "start_task", side_effect=task))
            stack.enter_context(patch.object(environment, "wait_for_tasks", side_effect=lambda ecs, deployment, arns: {arn: None for arn in arns}))
            for name in ("run_optional_setup", "check_lake_agent"):
                stack.enter_context(patch.object(environment, name))
            stack.enter_context(patch.object(environment, "rollout_services", side_effect=lambda *a, **kw: events.append(("rollout",))))
            stack.enter_context(patch.object(environment, "publish_frontend", side_effect=lambda *a: events.append(("frontend", a[-1]))))
            ssm.put_parameter.side_effect = lambda **kw: events.append(("parameter", kw))
            if failure:
                with self.assertRaisesRegex(RuntimeError, "migration failed"):
                    environment.resume(ssm, ecs, json.dumps(self.saved), session)
            else:
                environment.resume(ssm, ecs, json.dumps(self.saved), session)
        return events, preflight

    def test_resume_latest_preserves_settings_and_migrates_before_starting(self):
        latest = manifest()
        latest["artifacts"]["images"]["client-management"] = "1" * 40
        events, check = self.run_resume(latest)
        applies = [event[1] for event in events if event[0] == "apply"]
        self.assertEqual([v["start_services"] for v in applies], [False, True])
        for variables in applies:
            self.assertTrue(variables["enable_case_gmail"])
            self.assertTrue(variables["enable_lake"])
            self.assertTrue(variables["enable_transaction_simulator"])
            # A release saved before the Outreach sync switch was removed still carries it; it is ignored.
            self.assertNotIn("enable_outreach_sync", variables)
            self.assertEqual(variables["service_image_tags"]["client-management"], "1" * 40)
            self.assertEqual(variables["service_image_tags"]["user-management"], "a" * 40)
            self.assertEqual(variables["migration_image_tags"]["client-management"], "b" * 40)
        self.assertLess(events.index(("task", "migrate")), next(i for i, e in enumerate(events) if e[0] == "apply" and e[1]["start_services"]))
        self.assertLess(events.index(("rollout",)), events.index(("frontend", "e" * 40)))
        self.assertEqual(events[-1][1]["Value"], "running")
        check.assert_called_once()

    def test_migration_failure_never_starts_services_or_publishes_frontend(self):
        events, _ = self.run_resume(manifest(), failure=True)
        self.assertNotIn(("rollout",), events)
        self.assertFalse(any(e[0] == "frontend" for e in events))
        self.assertFalse(any(e[0] == "apply" and e[1]["start_services"] for e in events))
        self.assertFalse(any(e[0] == "parameter" and e[1]["Value"] == "running" for e in events))

    def test_legacy_environment_without_manifest_can_still_resume(self):
        events, _ = self.run_resume(None)
        self.assertIn(("frontend", self.saved["frontend"]), events)

    def test_missing_artifact_prevents_status_or_infrastructure_changes(self):
        session, ssm = MagicMock(), MagicMock()
        with patch.object(publication, "latest", return_value=manifest()), \
                patch.object(environment, "check_release_artifacts", side_effect=RuntimeError("missing image")), \
                patch.object(environment, "apply") as apply:
            with self.assertRaisesRegex(RuntimeError, "missing image"):
                environment.resume(ssm, MagicMock(), json.dumps(self.saved), session)
        apply.assert_not_called()
        ssm.put_parameter.assert_not_called()

    def test_failed_artifact_validation_never_promotes_candidate(self):
        with patch.object(environment, "artifact_versions", return_value=artifacts()), \
                patch.object(environment, "check_release_artifacts", side_effect=RuntimeError("missing image")), \
                patch.object(publication, "record") as record:
            with self.assertRaisesRegex(RuntimeError, "missing image"):
                environment.record_published_release(MagicMock(), "f" * 40, json.dumps(self.saved))
        record.assert_not_called()

    def test_cd_records_release_while_paused_without_touching_infrastructure(self):
        saved = json.dumps(self.saved)
        with patch.object(environment.boto3, "Session"), \
                patch.object(environment, "read_parameter", side_effect=["paused", saved]), \
                patch.object(environment, "record_published_release") as record, \
                patch.object(environment, "terraform") as terraform, \
                patch("sys.argv", ["environment.py", "deploy", "--revision", "f" * 40]):
            self.assertEqual(environment.main(), 0)
        self.assertEqual(record.call_args.args[1:], ("f" * 40, saved))
        terraform.assert_not_called()

    def test_cd_records_first_publication_without_starting_absent_environment(self):
        with patch.object(environment.boto3, "Session"), \
                patch.object(environment, "read_parameter", side_effect=[None, None]), \
                patch.object(environment, "record_published_release") as record, \
                patch.object(environment, "terraform") as terraform, \
                patch("sys.argv", ["environment.py", "deploy", "--revision", "f" * 40]):
            self.assertEqual(environment.main(), 0)
        self.assertEqual(record.call_args.args[1:], ("f" * 40, None))
        terraform.assert_not_called()

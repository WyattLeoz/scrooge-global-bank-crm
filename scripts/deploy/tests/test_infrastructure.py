import importlib.util
import json
from pathlib import Path
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("infrastructure", Path(__file__).parents[1] / "infrastructure.py")
infrastructure = importlib.util.module_from_spec(spec)
spec.loader.exec_module(infrastructure)
SHA = "a" * 40


class LifecycleTests(unittest.TestCase):
    def test_test_branch_can_apply_and_destroy_only_dev(self):
        for target in infrastructure.OPERATIONS:
            for operation in ("apply", "destroy"):
                with self.subTest(target=target, operation=operation):
                    args = (target, operation, SHA, "refs/heads/test/terraform-test", f"destroy-{target}")
                    if target == "dev":
                        infrastructure.validate_request(*args)
                    else:
                        with self.assertRaises(ValueError):
                            infrastructure.validate_request(*args)

    def test_other_refs_cannot_mutate_dev(self):
        for ref in ("refs/heads/feature", "refs/heads/test/terraform-test-other",
                    "refs/heads/feat/terraform-test", "refs/tags/test/terraform-test", "refs/pull/1/merge"):
            for operation in ("apply", "destroy"):
                with self.subTest(ref=ref, operation=operation), self.assertRaises(ValueError):
                    infrastructure.validate_request("dev", operation, SHA, ref, "destroy-dev")

    def test_branch_destroy_still_requires_exact_confirmation(self):
        for confirmation in ("", "destroy-foundation", "destroy-security"):
            with self.subTest(confirmation=confirmation), self.assertRaises(ValueError):
                infrastructure.validate_request("dev", "destroy", SHA, "refs/heads/test/terraform-test", confirmation)

    def test_supported_operations(self):
        for target, operations in infrastructure.OPERATIONS.items():
            for operation in operations:
                with self.subTest(target=target, operation=operation):
                    infrastructure.validate_request(target, operation, SHA, "refs/heads/main", f"destroy-{target}")

    def test_only_dev_can_be_paused_and_only_from_allowed_branches(self):
        for operation in ("pause", "resume"):
            infrastructure.validate_request("dev", operation, SHA, "refs/heads/main")
            with self.assertRaises(ValueError):
                infrastructure.validate_request("foundation", operation, SHA, "refs/heads/main")
            with self.assertRaises(ValueError):
                infrastructure.validate_request("dev", operation, SHA, "refs/heads/feature")

    def test_invalid_requests_never_invoke_terraform(self):
        cases = [("dev", "start", SHA, "refs/heads/main", ""),
                 ("security", "start", SHA, "refs/heads/main", ""),
                 ("tester", "destroy", SHA, "refs/heads/main", "destroy-tester"),
                 ("dev", "apply", SHA, "refs/heads/feature", ""),
                 ("foundation", "apply", SHA, "refs/heads/feature", ""),
                 ("dev", "destroy", SHA, "refs/heads/main", "destroy-security"),
                 ("security", "destroy", SHA, "refs/heads/main", "")]
        with patch.object(infrastructure.subprocess, "run") as run:
            for args in cases:
                with self.subTest(args=args), self.assertRaises(ValueError):
                    infrastructure.validate_request(*args)
            run.assert_not_called()

    @patch.object(infrastructure.subprocess, "run")
    def test_dev_apply_runs_full_startup_without_reviewed_commit(self, run):
        with patch.dict("os.environ", {"TARGET": "dev", "OPERATION": "apply", "GITHUB_SHA": SHA,
                                      "GITHUB_REF": "refs/heads/main"}, clear=True), \
                patch("sys.argv", ["infrastructure.py"]):
            self.assertEqual(infrastructure.main(), 0)
        command = run.call_args.args[0]
        self.assertTrue(command[1].endswith("environment.py"))
        self.assertEqual(command[2], "start")
        self.assertNotIn("--enable-notetaker", command)

    @patch.object(infrastructure.subprocess, "run")
    def test_dev_apply_passes_the_notetaker_switch(self, run):
        with patch.dict("os.environ", {"TARGET": "dev", "OPERATION": "apply", "GITHUB_SHA": SHA,
                                      "GITHUB_REF": "refs/heads/main", "NOTETAKER": "true"}, clear=True), \
                patch("sys.argv", ["infrastructure.py"]):
            self.assertEqual(infrastructure.main(), 0)
        self.assertIn("--enable-notetaker", run.call_args.args[0])

    def test_branch_plans_are_read_only(self):
        for target in infrastructure.OPERATIONS:
            for operation in ("plan", "destroy-plan"):
                infrastructure.validate_request(target, operation, SHA, "refs/heads/feature")

    @patch.object(infrastructure.subprocess, "run")
    def test_normal_persistent_apply_rejects_delete_and_replacement(self, run):
        for actions in (["delete"], ["create", "delete"], ["delete", "create"]):
            run.return_value.stdout = json.dumps({"resource_changes": [
                {"address": "aws_s3_bucket.retained", "change": {"actions": actions}}]})
            run.reset_mock()
            with self.assertRaises(ValueError):
                infrastructure.persistent("foundation", "apply")
            self.assertFalse(any("apply" in call.args[0] for call in run.call_args_list))

    @patch.object(infrastructure.subprocess, "run")
    def test_apply_consumes_the_fresh_saved_plan(self, run):
        run.return_value.stdout = json.dumps({"resource_changes": [
            {"address": "aws_ecr_repository.service", "change": {"actions": ["create"]}}]})
        infrastructure.persistent("foundation", "apply")
        commands = [call.args[0] for call in run.call_args_list]
        plan = next(command for command in commands if "plan" in command)
        saved = next(arg.removeprefix("-out=") for arg in plan if arg.startswith("-out="))
        self.assertEqual(commands[-1][-3:], ["apply", "-input=false", saved])
        self.assertIn("terraform/foundation", commands[-1][1].replace("\\", "/"))

    @patch.object(infrastructure.subprocess, "run")
    def test_plan_and_destroy_plan_do_not_apply(self, run):
        for operation in ("plan", "destroy-plan"):
            run.reset_mock()
            infrastructure.persistent("security", operation)
            commands = [call.args[0] for call in run.call_args_list]
            self.assertFalse(any("apply" in command for command in commands))
            self.assertEqual("-destroy" in commands[-1], operation == "destroy-plan")


if __name__ == "__main__":
    unittest.main()

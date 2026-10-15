import importlib.util
import json
from pathlib import Path
import unittest
from contextlib import ExitStack
from unittest.mock import MagicMock, patch

spec = importlib.util.spec_from_file_location("environment", Path(__file__).parents[1] / "environment.py")
environment = importlib.util.module_from_spec(spec)
spec.loader.exec_module(environment)


class DeliverySafetyTests(unittest.TestCase):
    def setUp(self):
        self.ecs = MagicMock()
        self.deployment = dict(cluster="dev", subnets=["subnet-a", "subnet-b"], security_group="sg-app")

    def invoke_successful_delivery(self, operation):
        events = []
        deployment = dict(self.deployment, services=["user-management", "client-management"],
                          provision_task="setup", bootstrap_root_task="bootstrap", previous_release_parameter="/dev/previous-release",
                          migration_tasks={"user-management": "migrate-user", "client-management": "migrate-client"},
                          service_tasks={"user-management": "user:2", "client-management": "client:2"},
                          service_minimum_counts={"user-management": 2, "client-management": 2}, website="https://example.test")
        release = {"images": {}, "tools": "old", "frontend": "old", "copilot": False,
                   "model": False, "model_image": "", "model_key": "", "ses_sender_identity": "example.test"}
        with ExitStack() as stack:
            session = stack.enter_context(patch.object(environment.boto3, "Session"))
            client = session.return_value.client.return_value
            client.describe_secret.return_value = {"VersionIdsToStages": {"version": ["AWSCURRENT"]}}
            client.update_service.side_effect = lambda **kwargs: events.append(("service", kwargs))
            client.put_parameter.side_effect = lambda **kwargs: events.append(("parameter", kwargs))
            stack.enter_context(patch.object(environment, "read_parameter", side_effect=[None, None] if operation == "start" else ["running", json.dumps(release)]))
            stack.enter_context(patch.object(environment, "terraform", return_value=json.dumps(deployment)))
            stack.enter_context(patch.object(environment, "require_email_delivery"))
            stack.enter_context(patch.object(environment, "require_images"))
            stack.enter_context(patch.object(environment, "apply", side_effect=lambda variables: events.append(("apply", variables["start_services"]))))
            stack.enter_context(patch.object(environment, "run_task", side_effect=lambda ecs, config, task: events.append(("task", task))))
            stack.enter_context(patch.object(environment, "wait_services", side_effect=lambda *args: events.append(("healthy", True))))
            stack.enter_context(patch.object(environment, "publish_frontend", side_effect=lambda *args: events.append(("frontend", True))))
            stack.enter_context(patch("sys.argv", ["environment.py", operation, "--revision", "a" * 40, "--ses-sender-identity", "example.test"]))
            self.assertEqual(environment.main(), 0)
        return events

    def test_start_bootstraps_after_migrations_before_activation(self):
        events = self.invoke_successful_delivery("start")
        tasks = [value for kind, value in events if kind == "task"]
        self.assertEqual(tasks, ["setup", "migrate-user", "migrate-client", "bootstrap"])
        self.assertLess(events.index(("task", "bootstrap")), events.index(("apply", True)))
        self.assertLess(events.index(("healthy", True)), events.index(("frontend", True)))
        updates = [value for kind, value in events if kind == "service"]
        self.assertEqual([item["desiredCount"] for item in updates], [0, 0, 2, 2])

    def test_deploy_preserves_capacity_and_does_not_reprovision(self):
        events = self.invoke_successful_delivery("deploy")
        self.assertEqual([value for kind, value in events if kind == "task"], ["migrate-user", "migrate-client"])
        snapshot_index = next(index for index, (kind, value) in enumerate(events) if kind == "parameter" and value["Name"] == "/dev/previous-release")
        self.assertLess(snapshot_index, events.index(("task", "migrate-user")))
        for kind, value in events:
            if kind == "service":
                self.assertNotIn("desiredCount", value)

    def test_task_placement_failure_is_not_success(self):
        self.ecs.run_task.return_value = {"failures": [{"reason": "capacity"}]}
        with self.assertRaises(RuntimeError):
            environment.run_task(self.ecs, self.deployment, "task:1")
        self.ecs.get_waiter.assert_not_called()

    def test_missing_exit_code_blocks_deployment(self):
        self.ecs.run_task.return_value = {"tasks": [{"taskArn": "task/1"}]}
        self.ecs.describe_tasks.return_value = {"tasks": [{"containers": [{"name": "migration"}]}]}
        with self.assertRaises(RuntimeError):
            environment.run_task(self.ecs, self.deployment, "task:1")

    def test_success_requires_every_container_to_exit_zero(self):
        self.ecs.run_task.return_value = {"tasks": [{"taskArn": "task/1"}]}
        self.ecs.describe_tasks.return_value = {"tasks": [{"containers": [{"exitCode": 0}, {"exitCode": 1}]}]}
        with self.assertRaises(RuntimeError):
            environment.run_task(self.ecs, self.deployment, "task:1")

    def test_successful_task_uses_private_network(self):
        self.ecs.run_task.return_value = {"tasks": [{"taskArn": "task/1"}]}
        self.ecs.describe_tasks.return_value = {"tasks": [{"containers": [{"exitCode": 0}]}]}
        environment.run_task(self.ecs, self.deployment, "task:1")
        config = self.ecs.run_task.call_args.kwargs["networkConfiguration"]["awsvpcConfiguration"]
        self.assertEqual(config["assignPublicIp"], "DISABLED")

    def test_stable_old_revision_after_rollback_is_failure(self):
        self.deployment.update(services=["user-management"], service_tasks={"user-management": "new:2"}, service_minimum_counts={"user-management": 2})
        self.ecs.describe_services.return_value = {"services": [{"serviceName": "user-management", "runningCount": 2, "desiredCount": 2, "taskDefinition": "old:1"}]}
        with self.assertRaises(RuntimeError):
            environment.wait_services(self.ecs, self.deployment)

    def test_autoscaled_capacity_is_healthy(self):
        self.deployment.update(services=["user-management"], service_tasks={"user-management": "new:2"}, service_minimum_counts={"user-management": 2})
        self.ecs.describe_services.return_value = {"services": [{"serviceName": "user-management", "runningCount": 5, "desiredCount": 5, "taskDefinition": "new:2"}]}
        environment.wait_services(self.ecs, self.deployment)

    def test_below_minimum_capacity_is_not_ready(self):
        self.deployment.update(services=["user-management"], service_tasks={"user-management": "new:2"}, service_minimum_counts={"user-management": 2})
        self.ecs.describe_services.return_value = {"services": [{"serviceName": "user-management", "runningCount": 1, "desiredCount": 1, "taskDefinition": "new:2"}]}
        with self.assertRaises(RuntimeError):
            environment.wait_services(self.ecs, self.deployment)

    def test_only_enabled_services_require_images(self):
        ecr = MagicMock()
        names = environment.enabled_services({"enable_copilot": False, "enable_model_endpoint": True})
        environment.require_images(ecr, "a" * 40, names)
        repositories = [call.kwargs["repositoryName"] for call in ecr.describe_images.call_args_list]
        self.assertEqual(repositories, ["scrooge-crm/user-management", "scrooge-crm/client-management", "scrooge-crm/database-tools"])

    def test_unverified_sender_blocks_start(self):
        ses = MagicMock()
        ses.get_account.return_value = {"SendingEnabled": True, "ProductionAccessEnabled": True}
        ses.get_email_identity.return_value = {"VerifiedForSendingStatus": False}
        with self.assertRaises(RuntimeError):
            environment.require_email_delivery(ses, "example.test", "")

    def test_sandbox_requires_verified_onboarding_recipient(self):
        ses = MagicMock()
        ses.get_account.return_value = {"SendingEnabled": True, "ProductionAccessEnabled": False}
        ses.get_email_identity.return_value = {"VerifiedForSendingStatus": True}
        with self.assertRaises(ValueError):
            environment.require_email_delivery(ses, "example.test", "")
        environment.require_email_delivery(ses, "example.test", "root@example.test")
        ses.get_email_identity.assert_called_with(EmailIdentity="root@example.test")

    def test_production_ses_does_not_require_recipient_verification(self):
        ses = MagicMock()
        ses.get_account.return_value = {"SendingEnabled": True, "ProductionAccessEnabled": True}
        ses.get_email_identity.return_value = {"VerifiedForSendingStatus": True}
        environment.require_email_delivery(ses, "example.test", "")
        ses.get_email_identity.assert_called_once_with(EmailIdentity="example.test")

    @patch.object(environment, "terraform")
    @patch.object(environment, "read_parameter", return_value=None)
    @patch.object(environment.boto3, "Session")
    def test_absent_environment_never_initializes_or_applies(self, session, parameter, terraform):
        with patch("sys.argv", ["environment.py", "deploy"]):
            self.assertEqual(environment.main(), 0)
        terraform.assert_not_called()

    @patch.object(environment, "terraform")
    @patch.object(environment, "read_parameter", side_effect=["provisioning", "{}"])
    @patch.object(environment.boto3, "Session")
    def test_partial_environment_requires_manual_recovery(self, session, parameter, terraform):
        with patch("sys.argv", ["environment.py", "deploy"]), self.assertRaises(RuntimeError):
            environment.main()
        terraform.assert_not_called()

    @patch.object(environment, "publish_frontend")
    @patch.object(environment, "run_task", side_effect=RuntimeError("migration failed"))
    @patch.object(environment, "apply")
    @patch.object(environment, "require_images")
    @patch.object(environment, "terraform")
    @patch.object(environment, "read_parameter")
    @patch.object(environment.boto3, "Session")
    def test_migration_failure_never_switches_services_or_frontend(self, session, parameter, terraform, images, apply, task, frontend):
        parameter.side_effect = ["running", json.dumps({"images": {}, "tools": "old", "frontend": "old",
            "copilot": False, "model": False, "model_image": "", "model_key": "", "ses_sender_identity": "example.test", "ses_test_recipient": ""})]
        terraform.return_value = json.dumps({"migration_tasks": {"user-management": "migration:2"}, "previous_release_parameter": "/dev/previous-release"})
        session.return_value.client.return_value.describe_secret.return_value = {"VersionIdsToStages": {"version": ["AWSCURRENT"]}}
        with patch("sys.argv", ["environment.py", "deploy", "--revision", "a" * 40]), self.assertRaises(RuntimeError):
            environment.main()
        apply.assert_called_once()
        session.return_value.client.return_value.update_service.assert_not_called()
        statuses = [call.kwargs["Value"] for call in session.return_value.client.return_value.put_parameter.call_args_list if call.kwargs["Name"] == environment.STATUS]
        self.assertEqual(statuses, ["deploying"])
        frontend.assert_not_called()

    @patch.object(environment, "apply")
    @patch.object(environment, "terraform")
    @patch.object(environment, "read_parameter", return_value=None)
    @patch.object(environment.boto3, "Session")
    def test_destroy_requires_explicit_confirmation(self, session, parameter, terraform, apply):
        with patch("sys.argv", ["environment.py", "destroy"]), self.assertRaises(ValueError):
            environment.main()
        apply.assert_not_called()

    @patch.object(environment, "apply")
    @patch.object(environment, "terraform")
    @patch.object(environment, "read_parameter", return_value=None)
    @patch.object(environment.boto3, "Session")
    def test_destroy_plan_never_applies_or_publishes(self, session, parameter, terraform, apply):
        with patch("sys.argv", ["environment.py", "destroy-plan"]):
            self.assertEqual(environment.main(), 0)
        terraform.assert_any_call("plan", "-destroy", "-input=false", "-no-color", variables={})
        apply.assert_not_called()
        session.return_value.client.return_value.put_parameter.assert_not_called()


if __name__ == "__main__":
    unittest.main()

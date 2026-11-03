import importlib.util
import json
import os
from pathlib import Path
import unittest
from contextlib import ExitStack
from unittest.mock import MagicMock, patch

spec = importlib.util.spec_from_file_location("environment", Path(__file__).parents[1] / "environment.py")
environment = importlib.util.module_from_spec(spec)
spec.loader.exec_module(environment)


def setUpModule():
    global artifact_patch, publication_patch, latest_patch, preflight_patch
    artifact_patch = patch.object(environment, "artifact_versions", side_effect=lambda revision: dict(
        images={name: revision for name in (*environment.IMPLEMENTED, "lake-exporter")},
        migrations={name: revision for name in environment.IMPLEMENTED}, tools=revision,
        simulator=revision, frontend=revision))
    artifact_patch.start()
    publication_patch = patch.object(environment, "record_published_release")
    latest_patch = patch.object(environment.published_release, "latest", return_value=None)
    preflight_patch = patch.object(environment, "check_release_artifacts")
    publication_patch.start()
    latest_patch.start()
    preflight_patch.start()


def tearDownModule():
    artifact_patch.stop()
    publication_patch.stop()
    latest_patch.stop()
    preflight_patch.stop()


def record_tasks(stack, events):
    """Record ("task", definition) as each one-off task starts and ("finished", definitions) when a batch stops."""
    stack.enter_context(patch.object(environment, "start_task",
                                     side_effect=lambda ecs, config, task: events.append(("task", task)) or task))
    stack.enter_context(patch.object(environment, "wait_for_tasks", side_effect=lambda ecs, config, arns: (
        events.append(("finished", tuple(arns))) or {arn: None for arn in arns})))


class DeliverySafetyTests(unittest.TestCase):
    def setUp(self):
        self.ecs = MagicMock()
        self.deployment = dict(cluster="dev", subnets=["subnet-a", "subnet-b"], security_group="sg-app")

    def invoke_successful_delivery(self, operation, **extra):
        events = []
        deployment = dict(self.deployment, **extra, services=["user-management", "client-management"],
                          provision_task="setup", bootstrap_root_task="bootstrap", seed_demo_task="seed", previous_release_parameter="/dev/previous-release",
                          migration_tasks={"user-management": "migrate-user", "client-management": "migrate-client"},
                          service_tasks={"user-management": "user:2", "client-management": "client:2"},
                          service_minimum_counts={"user-management": 2, "client-management": 2}, website="https://example.test")
        # A release recorded before Meeting Copilot or the Outreach sync switch was removed still
        # carries its flag, which is ignored.
        release = {"images": {"engagement-outreach": "old"}, "tools": "old", "frontend": "old", "copilot": False,
                   "outreach_sync": True, "model": False, "model_image": "", "model_key": "",
                   "ses_sender_identity": "example.test"}
        with ExitStack() as stack:
            session = stack.enter_context(patch.object(environment.boto3, "Session"))
            client = session.return_value.client.return_value
            client.describe_secret.return_value = {"VersionIdsToStages": {"version": ["AWSCURRENT"]}}
            client.describe_services.return_value = {"services": [{"taskDefinition": "old:1"}]}
            client.update_service.side_effect = lambda **kwargs: events.append(("service", kwargs))
            client.put_parameter.side_effect = lambda **kwargs: events.append(("parameter", kwargs))
            stack.enter_context(patch.object(environment, "read_parameter", side_effect=[None, None] if operation == "start" else ["running", json.dumps(release)]))
            stack.enter_context(patch.object(environment, "terraform", return_value=json.dumps(deployment)))
            stack.enter_context(patch.object(environment, "require_images"))
            stack.enter_context(patch.object(environment, "apply", side_effect=lambda variables: events.append(("apply", variables["start_services"]))))
            record_tasks(stack, events)
            stack.enter_context(patch.object(environment, "wait_services", side_effect=lambda *args: events.append(("healthy", True))))
            stack.enter_context(patch.object(environment, "publish_frontend", side_effect=lambda *args: events.append(("frontend", True))))
            stack.enter_context(patch("sys.argv", ["environment.py", operation, "--revision", "a" * 40]))
            self.assertEqual(environment.main(), 0)
            clients = [call.args[0] for call in session.return_value.client.call_args_list]
            self.assertNotIn("sesv2", clients)
            self.assertNotIn("ses", clients)
            client.get_account.assert_not_called()
            client.get_email_identity.assert_not_called()
            client.describe_secret.assert_not_called()
        return events

    def test_start_bootstraps_after_migrations_before_activation(self):
        events = self.invoke_successful_delivery("start")
        tasks = [value for kind, value in events if kind == "task"]
        self.assertEqual(tasks, ["setup", "migrate-user", "migrate-client", "bootstrap", "seed"])
        self.assertLess(events.index(("task", "seed")), events.index(("apply", True)))
        self.assertLess(events.index(("healthy", True)), events.index(("frontend", True)))
        updates = [value for kind, value in events if kind == "service"]
        self.assertEqual([item["desiredCount"] for item in updates], [0, 0, 2, 2])

    def test_deploy_preserves_capacity_and_does_not_reprovision(self):
        events = self.invoke_successful_delivery("deploy")
        self.assertEqual([value for kind, value in events if kind == "task"], ["migrate-user", "migrate-client", "seed"])
        snapshot_index = next(index for index, (kind, value) in enumerate(events) if kind == "parameter" and value["Name"] == "/dev/previous-release")
        self.assertLess(snapshot_index, events.index(("task", "migrate-user")))
        for kind, value in events:
            if kind == "service":
                self.assertNotIn("desiredCount", value)

    def test_migrations_run_together_and_setup_starts_after_all_of_them(self):
        events = self.invoke_successful_delivery("deploy", lake_setup_task="lake-setup")
        self.assertEqual([event for event in events if event[0] in ("task", "finished")], [
            ("task", "migrate-user"), ("task", "migrate-client"), ("finished", ("migrate-user", "migrate-client")),
            ("task", "seed"), ("task", "lake-setup"), ("finished", ("seed", "lake-setup"))])

    def test_start_keeps_provisioning_and_root_bootstrap_on_their_own(self):
        events = self.invoke_successful_delivery("start")
        self.assertEqual([event for event in events if event[0] in ("task", "finished")], [
            ("task", "setup"), ("finished", ("setup",)),
            ("task", "migrate-user"), ("task", "migrate-client"), ("finished", ("migrate-user", "migrate-client")),
            ("task", "bootstrap"), ("finished", ("bootstrap",)), ("task", "seed"), ("finished", ("seed",))])

    def ecs_running(self, outcomes, events):
        """An ECS mock whose tasks exit with the given code per task definition, recording starts and waits."""
        self.ecs.run_task.side_effect = lambda **kwargs: (
            events.append(("start", kwargs["taskDefinition"])) or {"tasks": [{"taskArn": "arn/" + kwargs["taskDefinition"]}]})
        self.ecs.get_waiter.return_value.wait.side_effect = lambda **kwargs: events.append(("wait", tuple(kwargs["tasks"])))
        self.ecs.describe_tasks.side_effect = lambda **kwargs: {"tasks": [
            {"taskArn": arn, "containers": [{"exitCode": outcomes[arn[len("arn/"):]]}]} for arn in kwargs["tasks"]]}

    def test_both_migrations_start_before_either_is_waited_for(self):
        events = []
        self.ecs_running({"migrate-user": 0, "migrate-client": 0}, events)
        deployment = dict(self.deployment, migration_tasks={"user-management": "migrate-user", "client-management": "migrate-client"})
        with patch("builtins.print"):
            environment.run_migrations(self.ecs, deployment)
        self.assertEqual(events, [("start", "migrate-user"), ("start", "migrate-client"),
                                  ("wait", ("arn/migrate-user", "arn/migrate-client"))])

    def test_one_failed_migration_fails_the_deploy_after_both_finish(self):
        events = []
        self.ecs_running({"migrate-user": 0, "migrate-client": 1}, events)
        deployment = dict(self.deployment, migration_tasks={"user-management": "migrate-user", "client-management": "migrate-client"})
        with patch("builtins.print"), self.assertRaises(RuntimeError) as failure:
            environment.run_migrations(self.ecs, deployment)
        self.assertIn("arn/migrate-client failed", str(failure.exception))
        self.assertNotIn("arn/migrate-user", str(failure.exception))
        self.assertEqual(events[-1], ("wait", ("arn/migrate-user", "arn/migrate-client")))

    def test_a_migration_that_cannot_start_still_waits_for_the_one_that_did(self):
        events = []
        self.ecs_running({"migrate-user": 0}, events)
        started = self.ecs.run_task.side_effect
        self.ecs.run_task.side_effect = lambda **kwargs: (
            {"failures": [{"reason": "capacity"}]} if kwargs["taskDefinition"] == "migrate-client" else started(**kwargs))
        deployment = dict(self.deployment, migration_tasks={"user-management": "migrate-user", "client-management": "migrate-client"})
        with patch("builtins.print"), self.assertRaises(RuntimeError):
            environment.run_migrations(self.ecs, deployment)
        self.assertEqual(events, [("start", "migrate-user"), ("wait", ("arn/migrate-user",))])

    def test_seed_and_lake_setup_run_together_and_each_failure_only_warns(self):
        events = []
        self.ecs_running({"seed": 1, "lake-setup": 0}, events)
        with patch("builtins.print") as printed:
            environment.run_optional_setup(self.ecs, dict(self.deployment, seed_demo_task="seed", lake_setup_task="lake-setup"))
        self.assertEqual(events, [("start", "seed"), ("start", "lake-setup"), ("wait", ("arn/seed", "arn/lake-setup"))])
        warnings = [call.args[0] for call in printed.call_args_list if call.args[0].startswith("::warning::")]
        self.assertEqual(len(warnings), 1)
        self.assertIn("Demo data was not seeded", warnings[0])

    def test_existing_release_email_fields_are_ignored(self):
        release = dict(images={}, tools="old", frontend="old", model=False,
                       model_image="", model_key="", ses_sender_identity="example.test",
                       ses_test_recipient="root@example.test")
        variables = environment.release_variables(release)
        self.assertNotIn("ses_sender_identity", variables)
        self.assertNotIn("ses_test_recipient", variables)

    def test_failed_demo_seed_only_warns(self):
        with patch.object(environment, "start_task", side_effect=RuntimeError("Task failed")) as task, \
                patch("builtins.print") as printed:
            environment.run_optional_setup(self.ecs, dict(self.deployment, seed_demo_task="seed"))
        task.assert_called_once()
        self.assertIn("Demo data was not seeded", printed.call_args.args[0])

    def test_seed_restarts_no_service(self):
        # The bank file producer reads the roster on every run, so a new roster needs no restart.
        with patch.object(environment, "settle_tasks", return_value={}):
            environment.run_optional_setup(self.ecs, dict(self.deployment, seed_demo_task="seed", simulator_service="core-banking-simulator"))
        self.ecs.update_service.assert_not_called()

    def test_release_records_the_simulator_flag(self):
        self.assertTrue(environment.release_variables({"images": {}, "tools": "t", "frontend": "f", "transaction_simulator": True})["enable_transaction_simulator"])
        self.assertFalse(environment.release_variables({"images": {}, "tools": "t", "frontend": "f"})["enable_transaction_simulator"])

    def test_environment_without_a_demo_seed_task_skips_it(self):
        environment.run_optional_setup(self.ecs, self.deployment)
        self.ecs.run_task.assert_not_called()
        self.ecs.get_waiter.assert_not_called()

    def test_task_placement_failure_is_not_success(self):
        self.ecs.run_task.return_value = {"failures": [{"reason": "capacity"}]}
        with self.assertRaises(RuntimeError):
            environment.run_task(self.ecs, self.deployment, "task:1")
        self.ecs.get_waiter.assert_not_called()

    def test_missing_exit_code_blocks_deployment(self):
        self.ecs.run_task.return_value = {"tasks": [{"taskArn": "task/1"}]}
        self.ecs.describe_tasks.return_value = {"tasks": [{"taskArn": "task/1", "containers": [{"name": "migration"}]}]}
        with self.assertRaises(RuntimeError):
            environment.run_task(self.ecs, self.deployment, "task:1")

    def test_success_requires_every_container_to_exit_zero(self):
        self.ecs.run_task.return_value = {"tasks": [{"taskArn": "task/1"}]}
        self.ecs.describe_tasks.return_value = {"tasks": [{"taskArn": "task/1", "containers": [{"exitCode": 0}, {"exitCode": 1}]}]}
        with self.assertRaises(RuntimeError):
            environment.run_task(self.ecs, self.deployment, "task:1")

    def test_successful_task_uses_private_network(self):
        self.ecs.run_task.return_value = {"tasks": [{"taskArn": "task/1"}]}
        self.ecs.describe_tasks.return_value = {"tasks": [{"taskArn": "task/1", "containers": [{"exitCode": 0}]}]}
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
        names = environment.enabled_services({})
        environment.require_images(ecr, "a" * 40, names)
        repositories = [call.kwargs["repositoryName"] for call in ecr.describe_images.call_args_list]
        self.assertEqual(repositories, ["scrooge-crm/user-management", "scrooge-crm/client-management",
                                    "scrooge-crm/client-request-case-management", "scrooge-crm/engagement-outreach", "scrooge-crm/database-tools"])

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
        for status in ("provisioning", "deploying", "unexpected"):
            parameter.side_effect = [status, "{}"]
            with self.subTest(status=status), patch("sys.argv", ["environment.py", "deploy"]), \
                    self.assertRaises(RuntimeError) as failure:
                environment.main()
            message = str(failure.exception)
            self.assertIn(repr(status), message)
            self.assertIn("Infrastructure Operations > Run workflow", message)
            self.assertIn("target=dev and operation=apply", message)
            self.assertIn("optional workload inputs", message)
            session.return_value.client.return_value.put_parameter.assert_not_called()
        terraform.assert_not_called()

    @patch.object(environment, "publish_frontend")
    @patch.object(environment, "start_task", side_effect=RuntimeError("migration failed"))
    @patch.object(environment, "apply")
    @patch.object(environment, "require_images")
    @patch.object(environment, "terraform")
    @patch.object(environment, "read_parameter")
    @patch.object(environment.boto3, "Session")
    def test_migration_failure_never_switches_services_or_frontend(self, session, parameter, terraform, images, apply, task, frontend):
        parameter.side_effect = ["running", json.dumps({"images": {"engagement-outreach": "old"}, "tools": "old", "frontend": "old",
            "model": False, "model_image": "", "model_key": "", "ses_sender_identity": "example.test", "ses_test_recipient": ""})]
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


class ScaledReaderTests(unittest.TestCase):
    def rds(self, members):
        rds = MagicMock()
        rds.exceptions.DBClusterNotFoundFault = type("DBClusterNotFoundFault", (Exception,), {})
        rds.exceptions.InvalidDBInstanceStateFault = type("InvalidDBInstanceStateFault", (Exception,), {})
        rds.describe_db_clusters.return_value = {"DBClusters": [{"DBClusterMembers": [
            {"DBInstanceIdentifier": name} for name in members]}]}
        return rds

    def test_only_readers_added_by_auto_scaling_are_deleted(self):
        rds = self.rds(["scrooge-crm-dev-writer", "scrooge-crm-dev-reader", "application-autoscaling-1a2b"])
        self.assertEqual(environment.remove_scaled_readers(rds), ["application-autoscaling-1a2b"])
        rds.delete_db_instance.assert_called_once_with(DBInstanceIdentifier="application-autoscaling-1a2b")
        rds.get_waiter.return_value.wait.assert_called_once()

    def test_an_absent_cluster_needs_nothing(self):
        rds = self.rds([])
        rds.describe_db_clusters.side_effect = rds.exceptions.DBClusterNotFoundFault()
        self.assertEqual(environment.remove_scaled_readers(rds), [])
        rds.delete_db_instance.assert_not_called()

    @patch.object(environment, "apply")
    @patch.object(environment, "terraform")
    @patch.object(environment, "read_parameter", return_value=None)
    @patch.object(environment.boto3, "Session")
    def test_destroy_removes_scaled_readers_before_terraform(self, session, parameter, terraform, apply):
        order = []
        with patch.object(environment, "remove_scaled_readers", side_effect=lambda rds: order.append("readers")), \
                patch("sys.argv", ["environment.py", "destroy", "--confirm", "destroy-dev"]):
            apply.side_effect = lambda variables, destroy=False: order.append(f"apply destroy={destroy}")
            self.assertEqual(environment.main(), 0)
        self.assertEqual(order, ["readers", "apply destroy=True"])


if __name__ == "__main__":
    unittest.main()


class SummaryTests(unittest.TestCase):
    def test_ready_address_goes_to_the_run_summary(self):
        import tempfile
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "summary.md"
            with patch.dict(os.environ, {"GITHUB_STEP_SUMMARY": str(path)}):
                environment.write_summary("https://example.cloudfront.net")
            self.assertIn("https://example.cloudfront.net", path.read_text())


class OutreachDeliveryTests(unittest.TestCase):
    def test_image_preflight_checks_each_selected_revision(self):
        release = dict(images={"client-management": "a" * 40, "lake-exporter": "b" * 40},
                       migrations={"client-management": "c" * 40}, tools="d" * 40, simulator="e" * 40)
        ecr = MagicMock()
        environment.require_images(ecr, "f" * 40, ["client-management"],
                                   include_lake=True, include_simulator=True, release=release)
        checks = {call.kwargs["repositoryName"]: call.kwargs["imageIds"]
                  for call in ecr.describe_images.call_args_list}
        self.assertEqual(checks["scrooge-crm/client-management"],
                         [{"imageTag": "a" * 40}, {"imageTag": "c" * 40 + "-migration"}])
        self.assertEqual(checks["scrooge-crm/database-tools"], [{"imageTag": "d" * 40}])
        self.assertEqual(checks["scrooge-crm/core-banking-simulator"], [{"imageTag": "e" * 40}])

    def test_unchanged_task_is_not_restarted_but_configuration_change_rolls_out(self):
        ecs = MagicMock()
        deployment = dict(cluster="dev", services=["user-management"],
                          service_tasks={"user-management": "user:2"})
        ecs.describe_services.return_value = {"services": [{"taskDefinition": "user:2"}]}
        with patch.object(environment, "wait_services"):
            environment.rollout_services(ecs, deployment)
            ecs.update_service.assert_not_called()
            # A Terraform-generated revision can change configuration without a new image.
            deployment["service_tasks"]["user-management"] = "user:3"
            environment.rollout_services(ecs, deployment)
        ecs.update_service.assert_called_once_with(cluster="dev", service="user-management", taskDefinition="user:3")

    def test_independent_versions_survive_pause_resume_and_legacy_fallback(self):
        release = dict(images={"client-management": "a" * 40},
                       migrations={"client-management": "b" * 40}, tools="c" * 40,
                       simulator="d" * 40, frontend="e" * 40)
        variables = environment.release_variables(release)
        self.assertEqual(variables["migration_image_tags"], release["migrations"])
        self.assertEqual(variables["simulator_image_tag"], release["simulator"])
        del release["migrations"], release["simulator"]
        variables = environment.release_variables(release)
        self.assertEqual(variables["migration_image_tags"], release["images"])
        self.assertEqual(variables["simulator_image_tag"], release["tools"])

    def test_plan_of_a_release_saved_with_the_old_sync_switch_ignores_it(self):
        release = {"images": {"engagement-outreach": "old"}, "tools": "old", "frontend": "old", "outreach_sync": True}
        self.assertNotIn("enable_outreach_sync", environment.release_variables(release))
        with patch.object(environment.boto3, "Session"), \
                patch.object(environment, "read_parameter", side_effect=["running", json.dumps(release)]), \
                patch.object(environment, "terraform") as terraform, \
                patch("sys.argv", ["environment.py", "plan", "--revision", "a" * 40]):
            self.assertEqual(environment.main(), 0)
        self.assertNotIn("enable_outreach_sync", terraform.call_args.kwargs["variables"])

    def test_receivers_are_healthy_before_outreach_is_updated(self):
        events = []
        ecs = MagicMock()
        ecs.update_service.side_effect = lambda **kwargs: events.append(("update", kwargs["service"]))
        deployment = dict(cluster="dev", services=["engagement-outreach", "user-management", "client-management"],
                          service_tasks={name: name + ":2" for name in environment.IMPLEMENTED},
                          service_minimum_counts={name: 2 for name in environment.IMPLEMENTED})
        with patch.object(environment, "wait_services", side_effect=lambda ecs, d: events.append(("healthy", d["services"]))):
            environment.rollout_services(ecs, deployment, restore_minimum=True)
        self.assertLess(events.index(("healthy", ["user-management", "client-management"])),
                        events.index(("update", "engagement-outreach")))

    def test_old_release_requires_full_setup_before_automatic_deploy(self):
        with patch.object(environment.boto3, "Session"), \
                patch.object(environment, "read_parameter", side_effect=["running", json.dumps({"images": {}})]), \
                patch.object(environment, "apply") as apply, \
                patch("sys.argv", ["environment.py", "deploy", "--revision", "a" * 40]):
            with self.assertRaisesRegex(RuntimeError, "first database/runtime setup"):
                environment.main()
            apply.assert_not_called()

    def test_receiver_failure_prevents_outreach_rollout(self):
        ecs = MagicMock()
        ecs.describe_services.return_value = {"services": [{"taskDefinition": "old:1"}]}
        deployment = dict(cluster="dev", services=["user-management", "engagement-outreach"],
                          service_tasks={"user-management": "user:2", "engagement-outreach": "outreach:2"})
        with patch.object(environment, "wait_services", side_effect=RuntimeError("receiver unhealthy")):
            with self.assertRaisesRegex(RuntimeError, "receiver unhealthy"):
                environment.rollout_services(ecs, deployment)
        self.assertEqual([call.kwargs["service"] for call in ecs.update_service.call_args_list], ["user-management"])

    def test_no_summary_file_outside_actions(self):
        with patch.dict(os.environ, {}, clear=True):
            environment.write_summary("https://example.cloudfront.net")



class PauseResumeTests(unittest.TestCase):
    deployment = dict(cluster="dev", subnets=["subnet-a"], security_group="sg-app",
                      services=["user-management", "client-management"], bootstrap_root_task="bootstrap", seed_demo_task="seed",
                      migration_tasks={"user-management": "migrate-user", "client-management": "migrate-client"},
                      service_tasks={"user-management": "user:2", "client-management": "client:2"},
                      service_minimum_counts={"user-management": 2, "client-management": 2}, website="https://example.test")
    release = {"images": {"engagement-outreach": "old"}, "tools": "old", "frontend": "old", "gmail": True,
               "model": False, "model_image": "", "model_key": ""}

    def run_operation(self, operation, status):
        events = []
        with ExitStack() as stack:
            session = stack.enter_context(patch.object(environment.boto3, "Session"))
            client = session.return_value.client.return_value
            client.update_service.side_effect = lambda **kwargs: events.append(("service", kwargs.get("desiredCount")))
            client.put_parameter.side_effect = lambda **kwargs: events.append(("status", kwargs["Value"]))
            stack.enter_context(patch.object(environment, "read_parameter", side_effect=[status, json.dumps(self.release)]))
            stack.enter_context(patch.object(environment, "terraform", return_value=json.dumps(self.deployment)))
            stack.enter_context(patch.object(environment, "apply", side_effect=lambda variables: events.append(("apply", variables["paused"], variables["start_services"], variables["enable_case_gmail"]))))
            record_tasks(stack, events)
            stack.enter_context(patch.object(environment, "wait_services", side_effect=lambda *args: events.append(("healthy",))))
            stack.enter_context(patch.object(environment, "publish_frontend", side_effect=lambda *args: events.append(("frontend",))))
            stack.enter_context(patch("sys.argv", ["environment.py", operation, "--revision", "a" * 40]))
            result = environment.main()
        return result, events

    def test_pause_stops_tasks_before_removing_nat_and_keeps_the_release(self):
        result, events = self.run_operation("pause", "running")
        self.assertEqual(result, 0)
        self.assertEqual(events[:2], [("service", 0), ("service", 0)])
        self.assertIn(("apply", True, False, True), events)
        self.assertEqual(events[-1], ("status", "paused"))
        self.assertNotIn(("frontend",), events)
        self.assertFalse([e for e in events if e[0] == "task"])

    def test_resume_wakes_the_database_via_migrations_then_bootstraps_then_starts(self):
        result, events = self.run_operation("resume", "paused")
        self.assertEqual(result, 0)
        self.assertIn(("apply", False, False, True), events)
        self.assertIn(("apply", False, True, True), events)
        self.assertLess(events.index(("apply", False, False, True)), events.index(("task", "migrate-user")))
        self.assertLess(events.index(("task", "migrate-client")), events.index(("apply", False, True, True)))
        self.assertLess(events.index(("healthy",)), events.index(("frontend",)))
        tasks = [e[1] for e in events if e[0] == "task"]
        self.assertEqual(tasks, ["migrate-user", "migrate-client", "bootstrap", "seed"])
        self.assertLess(events.index(("task", "seed")), events.index(("service", 2)))
        self.assertEqual(events[-1], ("status", "running"))

    def test_pause_and_resume_refuse_the_wrong_state(self):
        for operation, status in (("pause", "paused"), ("resume", "running"), ("pause", None), ("resume", "provisioning")):
            with self.subTest(operation=operation, status=status):
                with self.assertRaises(RuntimeError):
                    self.run_operation(operation, status)

    @patch.object(environment, "terraform")
    @patch.object(environment, "read_parameter", side_effect=["paused", "{}"])
    @patch.object(environment.boto3, "Session")
    def test_cd_skips_deploy_while_paused(self, session, parameter, terraform):
        with patch("sys.argv", ["environment.py", "deploy", "--revision", "a" * 40]):
            self.assertEqual(environment.main(), 0)
        terraform.assert_not_called()


class LakeTests(unittest.TestCase):
    def test_lake_login_is_set_up_after_migrations_and_never_blocks(self):
        deployment = {"lake_setup_task": "lake-setup"}
        with patch.object(environment, "start_task", side_effect=RuntimeError("no image")) as run, \
                patch("builtins.print") as printed:
            environment.run_optional_setup(MagicMock(), deployment)
        run.assert_called_once()
        self.assertIn("::warning::The data lake login was not set up", printed.call_args.args[0])
        with patch.object(environment, "start_task") as run:
            environment.run_optional_setup(MagicMock(), {"lake_setup_task": None})
        run.assert_not_called()

    def test_a_failed_lake_agent_warns_and_never_blocks(self):
        ecs = MagicMock()
        ecs.describe_services.return_value = {"services": [{"runningCount": 0, "desiredCount": 1, "deployments": []}]}
        with patch("builtins.print") as printed:
            environment.check_lake_agent(ecs, {"cluster": "c", "lake_agent_service": "lake-agent"})
        self.assertIn("::warning::The lake agent is not running", printed.call_args.args[0])
        ecs = MagicMock()
        environment.check_lake_agent(ecs, {"cluster": "c", "lake_agent_service": None})
        ecs.get_waiter.assert_not_called()

    def test_lake_follows_the_stored_release_and_its_image_is_required_only_when_on(self):
        release = {"images": {"engagement-outreach": "old"}, "tools": "old", "frontend": "old", "model": False, "model_image": "", "model_key": ""}
        self.assertFalse(environment.release_variables(release)["enable_lake"])
        self.assertTrue(environment.release_variables(dict(release, lake=True))["enable_lake"])
        ecr = MagicMock()
        environment.require_images(ecr, "a" * 40, [], include_lake=True)
        self.assertIn("scrooge-crm/lake-exporter", [call.kwargs["repositoryName"] for call in ecr.describe_images.call_args_list])


class NotetakerTests(unittest.TestCase):
    def test_a_notetaker_that_does_not_start_warns_and_never_blocks(self):
        ecs = MagicMock()
        ecs.describe_services.return_value = {"services": [
            {"serviceName": "notetaker-transcription", "runningCount": 1, "desiredCount": 1, "deployments": []},
            {"serviceName": "vexa", "runningCount": 0, "desiredCount": 1, "deployments": []}]}
        with patch("builtins.print") as printed:
            environment.check_notetaker(ecs, {"cluster": "c", "notetaker_services": ["notetaker-transcription", "vexa"]})
        self.assertIn("::warning::The notetaker is not running (vexa: 0 of 1", printed.call_args.args[0])
        ecs = MagicMock()
        environment.check_notetaker(ecs, {"cluster": "c", "notetaker_services": []})
        ecs.get_waiter.assert_not_called()

    def test_notetaker_follows_the_stored_release_and_its_image_is_required_only_when_on(self):
        release = {"images": {"engagement-outreach": "old"}, "tools": "old", "frontend": "old"}
        self.assertFalse(environment.release_variables(release)["enable_notetaker"])
        self.assertTrue(environment.release_variables(dict(release, notetaker=True))["enable_notetaker"])
        ecr = MagicMock()
        environment.require_images(ecr, "a" * 40, [])
        self.assertNotIn("scrooge-crm/notetaker-transcription", [call.kwargs["repositoryName"] for call in ecr.describe_images.call_args_list])
        environment.require_images(ecr, "a" * 40, [], include_notetaker=True)
        self.assertIn("scrooge-crm/notetaker-transcription", [call.kwargs["repositoryName"] for call in ecr.describe_images.call_args_list])


class HttpsTargetsGuardTests(unittest.TestCase):
    """The load balancer forwards only to the HTTPS:8443 target groups, so the runner refuses to apply while
    a service still has no load balancer on 8443: dev never finished #175's switch, and the cut would send
    that service's traffic to a group with no targets."""

    deployment = dict(cluster="dev", subnets=["subnet-a"], security_group="sg-app", services=["user-management"],
                      provision_task="setup", bootstrap_root_task="bootstrap", seed_demo_task="seed",
                      runtime_keys_task="keys", previous_release_parameter="/dev/previous-release",
                      migration_tasks={"user-management": "migrate-user"}, service_tasks={"user-management": "user:3"},
                      service_minimum_counts={"user-management": 2}, website="https://example.test")

    @staticmethod
    def service(name, ports, status="ACTIVE"):
        return {"serviceName": name, "status": status, "taskDefinition": "user:2",
                "loadBalancers": [{"containerPort": port} for port in ports]}

    @staticmethod
    def ecs(services):
        ecs = MagicMock()
        ecs.describe_services.return_value = {"services": services}
        return ecs

    def test_a_new_environment_passes(self):
        ecs = MagicMock()
        ecs.describe_services.side_effect = environment.ClientError(
            {"Error": {"Code": "ClusterNotFoundException", "Message": "missing"}}, "DescribeServices")
        environment.require_https_targets(ecs)
        environment.require_https_targets(self.ecs([]))
        environment.require_https_targets(self.ecs([self.service("user-management", (8080,), status="INACTIVE")]))

    def test_other_ecs_errors_are_not_mistaken_for_a_new_environment(self):
        ecs = MagicMock()
        ecs.describe_services.side_effect = environment.ClientError(
            {"Error": {"Code": "AccessDeniedException", "Message": "no"}}, "DescribeServices")
        with self.assertRaises(environment.ClientError):
            environment.require_https_targets(ecs)

    def test_services_attached_on_8443_pass(self):
        # As #175 left them (both groups), and as this release leaves them (HTTPS only).
        environment.require_https_targets(self.ecs([self.service("user-management", (8080, 8443)),
                                                    self.service("lake-agent", (8443,))]))

    def test_checks_every_service_and_the_lake_agent(self):
        ecs = self.ecs([])
        environment.require_https_targets(ecs)
        self.assertEqual(ecs.describe_services.call_args.kwargs,
                         {"cluster": "scrooge-crm-dev", "services": [*environment.IMPLEMENTED, "lake-agent"]})

    def test_a_service_without_8443_is_refused_by_name(self):
        ecs = self.ecs([self.service("user-management", (8080, 8443)), self.service("client-management", (8080,)),
                        self.service("lake-agent", (8080,))])
        with self.assertRaises(RuntimeError) as raised:
            environment.require_https_targets(ecs)
        self.assertIn("client-management, lake-agent still have no load balancer on port 8443", str(raised.exception))

    def run_main(self, operation, services=None, missing_cluster=False, status="running"):
        events = []
        release = {"images": {"engagement-outreach": "old"}, "tools": "old", "frontend": "old"}
        with ExitStack() as stack:
            session = stack.enter_context(patch.object(environment.boto3, "Session"))
            client = session.return_value.client.return_value
            client.describe_secret.return_value = {"VersionIdsToStages": {"version": ["AWSCURRENT"]}}
            if missing_cluster:
                client.describe_services.side_effect = environment.ClientError(
                    {"Error": {"Code": "ClusterNotFoundException", "Message": "missing"}}, "DescribeServices")
            else:
                client.describe_services.return_value = {"services": services}
            client.update_service.side_effect = lambda **kwargs: events.append(("rollout",))
            client.put_parameter.side_effect = lambda **kwargs: events.append(("status", kwargs["Value"]))
            parameters = [None, None] if operation == "start" else [status, json.dumps(release)]
            stack.enter_context(patch.object(environment, "read_parameter", side_effect=parameters))
            stack.enter_context(patch.object(environment, "terraform", return_value=json.dumps(self.deployment)))
            stack.enter_context(patch.object(environment, "require_images"))
            stack.enter_context(patch.object(environment, "apply", side_effect=lambda variables: events.append(("apply",))))
            record_tasks(stack, events)
            stack.enter_context(patch.object(environment, "wait_services", side_effect=lambda *args: events.append(("healthy",))))
            stack.enter_context(patch.object(environment, "publish_frontend", side_effect=lambda *args: events.append(("frontend",))))
            stack.enter_context(patch("builtins.print"))
            stack.enter_context(patch("sys.argv", ["environment.py", operation, "--revision", "a" * 40]))
            environment.main()
        return events

    def test_a_fresh_start_applies(self):
        events = self.run_main("start", missing_cluster=True)
        self.assertEqual([event for event in events if event[0] == "apply"], [("apply",), ("apply",)])
        self.assertEqual(events[-1], ("status", "running"))

    def test_a_deploy_on_https_applies_once(self):
        events = self.run_main("deploy", [self.service("user-management", (8080, 8443))])
        self.assertEqual([event for event in events if event[0] == "apply"], [("apply",)])
        self.assertLess(events.index(("apply",)), events.index(("frontend",)))

    def test_a_deploy_before_the_switch_finished_is_refused(self):
        with self.assertRaisesRegex(RuntimeError, "never finished the switch to HTTPS"):
            self.run_main("deploy", [self.service("user-management", (8080,))])

    def test_the_refusal_comes_before_any_status_change_or_apply(self):
        events = []
        with patch.object(environment, "apply", side_effect=lambda variables: events.append("apply")), \
                patch.object(environment, "require_https_targets", side_effect=RuntimeError("refused")):
            for operation, status in (("deploy", "running"), ("start", None), ("pause", "running"), ("resume", "paused")):
                with self.subTest(operation=operation):
                    with ExitStack() as stack:
                        session = stack.enter_context(patch.object(environment.boto3, "Session"))
                        client = session.return_value.client.return_value
                        client.put_parameter.side_effect = lambda **kwargs: events.append("status")
                        client.update_service.side_effect = lambda **kwargs: events.append("service")
                        release = json.dumps({"images": {"engagement-outreach": "old"}, "tools": "old", "frontend": "old"})
                        stack.enter_context(patch.object(environment, "read_parameter", side_effect=[status, None if status is None else release]))
                        stack.enter_context(patch.object(environment, "terraform", return_value="{}"))
                        stack.enter_context(patch.object(environment, "require_images"))
                        stack.enter_context(patch("sys.argv", ["environment.py", operation, "--revision", "a" * 40]))
                        with self.assertRaisesRegex(RuntimeError, "refused"):
                            environment.main()
        self.assertEqual(events, [])

    def test_missing_runtime_keys_are_made_before_migrations_and_the_seed(self):
        events = self.run_main("deploy", [self.service("user-management", (8080, 8443))])
        tasks = [event[1] for event in events if event[0] == "task"]
        self.assertEqual(tasks, ["keys", "migrate-user", "seed"])

    def test_runtime_keys_task_is_required(self):
        with patch.object(environment, "run_task", side_effect=RuntimeError("failed")):
            with self.assertRaises(RuntimeError):
                environment.ensure_runtime_keys(MagicMock(), {"runtime_keys_task": "keys"})
        with patch.object(environment, "run_task") as task:
            environment.ensure_runtime_keys(MagicMock(), {})
        task.assert_not_called()

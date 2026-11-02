import importlib.util
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import MagicMock, patch

from botocore.exceptions import ClientError

spec = importlib.util.spec_from_file_location("artifacts", Path(__file__).parents[1] / "artifacts.py")
artifacts = importlib.util.module_from_spec(spec)
spec.loader.exec_module(artifacts)


class ArtifactHistoryTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.root_patch = patch.object(artifacts, "ROOT", self.root)
        self.root_patch.start()
        self.addCleanup(self.root_patch.stop)
        self.git("init", "-q")
        self.git("config", "user.name", "Delivery Tests")
        self.git("config", "user.email", "delivery@example.test")
        for item in artifacts.artifact_specs():
            self.write(item["dockerfile"], "FROM scratch\n")
        self.write("frontend/package.json", "{}")
        self.initial = self.commit("initial")

    def git(self, *args):
        return subprocess.run(["git", *args], cwd=self.root, check=True,
                              text=True, capture_output=True).stdout.strip()

    def write(self, path, text):
        target = self.root / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text)

    def commit(self, message):
        self.git("add", ".")
        self.git("commit", "-qm", message)
        return self.git("rev-parse", "HEAD")

    def test_service_change_keeps_other_images_migrations_tools_and_frontend(self):
        self.write("services/client-management/src/main/java/Client.java", "class Client {}")
        changed = self.commit("client only")
        release = artifacts.versions("HEAD")
        self.assertEqual(release["images"]["client-management"], changed)
        self.assertEqual(release["images"]["user-management"], self.initial)
        self.assertEqual(release["migrations"]["client-management"], self.initial)
        self.assertEqual(release["tools"], self.initial)
        self.assertEqual(release["frontend"], self.initial)

    def test_a_java_start_up_script_rebuilds_only_its_image(self):
        self.write("services/user-management/docker/alb-tls.sh", "#!/bin/sh\n")
        changed = self.commit("start-up script only")
        release = artifacts.versions("HEAD")
        self.assertEqual(release["images"]["user-management"], changed)
        self.assertEqual(release["images"]["client-management"], self.initial)
        self.assertEqual(release["migrations"]["user-management"], self.initial)

    def test_runtime_keys_script_rebuilds_the_tools_image(self):
        self.write("scripts/db/runtime_keys.py", "# runtime keys")
        changed = self.commit("runtime keys")
        release = artifacts.versions("HEAD")
        self.assertEqual(release["tools"], changed)
        self.assertEqual(set(release["images"].values()), {self.initial})

    def test_shared_migration_recipe_changes_all_migrations_only(self):
        self.write("scripts/db/migration.Dockerfile", "FROM flyway\n")
        changed = self.commit("migration recipe")
        release = artifacts.versions("HEAD")
        self.assertEqual(set(release["migrations"].values()), {changed})
        self.assertEqual(set(release["images"].values()), {self.initial})

    def test_simulator_and_frontend_are_independent(self):
        self.write("services/client-management/simulator/Dockerfile", "FROM simulator\n")
        simulator = self.commit("simulator")
        self.write("frontend/package.json", '{"new": true}')
        frontend = self.commit("frontend")
        release = artifacts.versions("HEAD")
        self.assertEqual(release["simulator"], simulator)
        self.assertEqual(release["frontend"], frontend)
        self.assertEqual(release["images"]["client-management"], self.initial)

    def test_docs_commit_does_not_lose_an_earlier_unpublished_change(self):
        self.write("services/user-management/src/User.java", "class User {}")
        changed = self.commit("service change whose CD failed")
        self.write("docs/note.md", "documentation")
        self.commit("docs only")
        self.assertEqual(artifacts.versions("HEAD")["images"]["user-management"], changed)

    def test_service_readme_does_not_rebuild_any_image(self):
        before = artifacts.versions("HEAD")
        self.write("services/client-management/README.md", "Updated documentation")
        self.commit("service docs")
        self.assertEqual(artifacts.versions("HEAD"), before)

    def test_sql_selects_only_its_service_and_migration_image(self):
        self.write("services/client-management/src/main/resources/db/migration/V2__new.sql", "SELECT 1;")
        changed = self.commit("client SQL")
        release = artifacts.versions("HEAD")
        self.assertEqual(release["images"]["client-management"], changed)
        self.assertEqual(release["migrations"]["client-management"], changed)
        self.assertEqual(release["migrations"]["user-management"], self.initial)

    def test_shared_build_runner_selects_all_images(self):
        self.write("scripts/deploy/image.py", "# new build recipe")
        changed = self.commit("shared build runner")
        release = artifacts.versions("HEAD")
        self.assertEqual(set(release["images"].values()), {changed})
        self.assertEqual(set(release["migrations"].values()), {changed})
        self.assertEqual(release["tools"], changed)
        self.assertEqual(release["simulator"], changed)

    def test_shallow_history_is_rejected(self):
        result = subprocess.CompletedProcess([], 0, stdout="true\n")
        with patch.object(artifacts.subprocess, "run", return_value=result):
            with self.assertRaisesRegex(ValueError, "fetch-depth"):
                artifacts.versions("HEAD")


class ArtifactSelectionTests(unittest.TestCase):
    release = dict(images={name: "a" * 40 for name in artifacts.SERVICES},
                   migrations={name: "b" * 40 for name in artifacts.SERVICES if name not in artifacts.OPTIONAL},
                   tools="c" * 40, simulator="d" * 40)

    def error(self, code):
        return ClientError({"Error": {"Code": code}}, "DescribeImages")

    def test_published_images_are_reused_without_building(self):
        selected, reused, unavailable = artifacts.missing_images(MagicMock(), self.release)
        self.assertEqual(selected, [])
        self.assertEqual(len(reused), 12)
        self.assertEqual(unavailable, [])

    def test_only_missing_artifact_is_selected_and_uses_its_own_version(self):
        ecr = MagicMock()
        def describe(**kwargs):
            if kwargs["imageIds"] == [{"imageTag": "b" * 40 + "-migration"}] and kwargs["repositoryName"].endswith("client-management"):
                raise self.error("ImageNotFoundException")
            return {}
        ecr.describe_images.side_effect = describe
        selected, _, _ = artifacts.missing_images(ecr, self.release)
        self.assertEqual([item["name"] for item in selected], ["client-management-migration"])
        self.assertEqual(selected[0]["tag"], "b" * 40 + "-migration")

    def test_access_denied_fails_instead_of_triggering_rebuild(self):
        ecr = MagicMock()
        ecr.describe_images.side_effect = self.error("AccessDeniedException")
        with self.assertRaises(ClientError):
            artifacts.missing_images(ecr, self.release)

    def test_optional_missing_repository_is_reported_but_required_one_fails(self):
        ecr = MagicMock()
        def describe(**kwargs):
            if kwargs["repositoryName"].endswith("lake-exporter"):
                raise self.error("RepositoryNotFoundException")
            return {}
        ecr.describe_images.side_effect = describe
        self.assertEqual(artifacts.missing_images(ecr, self.release)[2], ["lake-exporter"])
        ecr.describe_images.side_effect = self.error("RepositoryNotFoundException")
        with self.assertRaises(ClientError):
            artifacts.missing_images(ecr, self.release)

    def test_frontend_missing_vs_forbidden(self):
        s3 = MagicMock()
        self.assertFalse(artifacts.frontend_missing(s3, "bucket", "revision"))
        s3.head_object.side_effect = self.error("404")
        self.assertTrue(artifacts.frontend_missing(s3, "bucket", "revision"))
        s3.head_object.side_effect = self.error("403")
        with self.assertRaises(ClientError):
            artifacts.frontend_missing(s3, "bucket", "revision")

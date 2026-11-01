"""The case service's Vexa key is minted only when it doesn't work, and never printed."""
import importlib.util
import io
from pathlib import Path
import unittest
from unittest.mock import MagicMock, patch

spec = importlib.util.spec_from_file_location("notetaker_key", Path(__file__).parents[1] / "notetaker_key.py")
notetaker_key = importlib.util.module_from_spec(spec)
spec.loader.exec_module(notetaker_key)

ENVIRONMENT = {"AWS_REGION": "ap-southeast-1", "KEY_SECRET_ID": "key-secret", "ADMIN_API_TOKEN": "synthetic-admin",
               "CLUSTER": "scrooge-crm-dev", "CASE_SERVICE": "client-request-case-management"}


class FakeVexa:
    """Vexa's admin API and gateway, answering as v0.12.29 does."""

    def __init__(self, valid_keys=()):
        self.valid, self.calls = set(valid_keys), []

    def __call__(self, method, url, headers=None, body=None):
        path = url.split(":", 2)[2].split("/", 1)[1]
        self.calls.append((method, "/" + path, body))
        if path == "health":
            return 200, {"status": "ok"}
        if path == "bots/status":
            return (200, {"running_bots": []}) if headers["X-API-Key"] in self.valid else (401, None)
        if headers.get("X-Admin-API-Key") != "synthetic-admin":
            return 403, None
        if path == "admin/users":
            return 201, {"id": 7, "email": body["email"]}
        if path == "admin/users/7/tokens":
            self.valid.add("vxa_bot_synthetic-new")
            return 201, {"id": 1, "token": "vxa_bot_synthetic-new", "user_id": 7, "scopes": body["scopes"]}
        return 404, None


class NotetakerKeyTests(unittest.TestCase):
    def run_main(self, vexa, stored):
        session, secrets, ecs = MagicMock(), MagicMock(), MagicMock()
        session.client.side_effect = lambda name: {"secretsmanager": secrets, "ecs": ecs}[name]
        secrets.get_secret_value.return_value = {"SecretString": stored}
        output = io.StringIO()
        with patch.dict("os.environ", ENVIRONMENT), patch.object(notetaker_key.boto3, "Session", return_value=session), \
                patch.object(notetaker_key, "call", vexa), patch("sys.stdout", output), patch("sys.stderr", output):
            result = notetaker_key.main()
        return result, secrets, ecs, output.getvalue()

    def test_a_working_key_is_kept_and_nothing_restarts(self):
        result, secrets, ecs, _ = self.run_main(FakeVexa(valid_keys={"vxa_bot_synthetic-old"}), "vxa_bot_synthetic-old")
        self.assertEqual(result, 0)
        secrets.put_secret_value.assert_not_called()
        ecs.update_service.assert_not_called()

    def test_the_placeholder_is_replaced_and_the_case_service_restarted(self):
        vexa = FakeVexa()
        result, secrets, ecs, output = self.run_main(vexa, "pending-first-vexa-start")
        self.assertEqual(result, 0)
        secrets.put_secret_value.assert_called_once_with(SecretId="key-secret", SecretString="vxa_bot_synthetic-new")
        ecs.update_service.assert_called_once_with(cluster="scrooge-crm-dev", service="client-request-case-management", forceNewDeployment=True)
        self.assertIn(("POST", "/admin/users/7/tokens", {"scopes": ["bot", "tx"], "name": "scrooge-crm-case-service"}), vexa.calls)
        self.assertNotIn("synthetic", output)

    def test_a_refused_mint_fails_without_storing_or_restarting(self):
        vexa = FakeVexa()
        with patch.dict(ENVIRONMENT, {"ADMIN_API_TOKEN": "wrong"}):
            result, secrets, ecs, output = self.run_main(vexa, "pending-first-vexa-start")
        self.assertEqual(result, 1)
        secrets.put_secret_value.assert_not_called()
        ecs.update_service.assert_not_called()
        self.assertIn("refused the case service's user (403)", output)

    def test_unexpected_errors_print_only_their_kind(self):
        def broken(*_):
            raise ValueError("vxa_bot_synthetic-leak")
        result, _, _, output = self.run_main(broken, "pending-first-vexa-start")
        self.assertEqual(result, 1)
        self.assertNotIn("synthetic-leak", output)
        self.assertIn("ValueError", output)


if __name__ == "__main__":
    unittest.main()

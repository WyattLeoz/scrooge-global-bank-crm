"""Runtime provisioning is idempotent and does not expose credential values."""
import importlib.util
from pathlib import Path
import unittest
from unittest.mock import MagicMock

spec = importlib.util.spec_from_file_location("provision", Path(__file__).parents[1] / "provision.py")
provision = importlib.util.module_from_spec(spec)
spec.loader.exec_module(provision)


class RuntimeTests(unittest.TestCase):
    def test_existing_machine_credentials_and_audit_keys_are_preserved(self):
        store, cognito = MagicMock(), MagicMock()
        store.describe_secret.return_value = {"VersionIdsToStages": {"v1": ["AWSCURRENT"]}}
        names = ("client-machine", "outreach-machine", "client-crypto", "case-crypto", "verification", "outreach-audit")
        provision.provision_runtime(store, cognito, dict(zip(names, names)),
                                    {"client-machine": "client", "outreach-machine": "outreach"}, "pool")
        store.put_secret_value.assert_not_called()
        cognito.describe_user_pool_client.assert_not_called()

    def test_missing_runtime_values_are_created_once(self):
        store, cognito = MagicMock(), MagicMock()
        present = set()
        store.describe_secret.side_effect = lambda SecretId: {"VersionIdsToStages": {"v1": ["AWSCURRENT"]}} if SecretId in present else {}
        store.put_secret_value.side_effect = lambda SecretId, SecretString: present.add(SecretId)
        cognito.describe_user_pool_client.return_value = {"UserPoolClient": {"ClientSecret": "synthetic-test-only"}}
        names = ("outreach-machine", "client-crypto", "case-crypto", "verification", "outreach-audit")
        for _ in range(2):
            provision.provision_runtime(store, cognito, dict(zip(names, names)), {"outreach-machine": "outreach"}, "pool")
        self.assertEqual(store.put_secret_value.call_count, 5)
        cognito.describe_user_pool_client.assert_called_once_with(UserPoolId="pool", ClientId="outreach")

    def test_notetaker_tokens_are_made_only_while_it_is_on(self):
        store, cognito = MagicMock(), MagicMock()
        store.describe_secret.side_effect = lambda SecretId: {"VersionIdsToStages": {"v1": ["AWSCURRENT"]}} if SecretId.endswith("crypto") or SecretId in ("verification", "outreach-audit") else {}
        names = ("client-crypto", "case-crypto", "verification", "outreach-audit")
        provision.provision_runtime(store, cognito, dict(zip(names, names)), {}, "pool")
        store.put_secret_value.assert_not_called()
        names += ("notetaker-transcription", "vexa-admin", "notetaker-vexa-key")
        provision.provision_runtime(store, cognito, dict(zip(names, names)), {}, "pool")
        made = {call.kwargs["SecretId"]: call.kwargs["SecretString"] for call in store.put_secret_value.call_args_list}
        # The Vexa key is Vexa's to mint, by the key task beside it.
        self.assertEqual(set(made), {"notetaker-transcription", "vexa-admin"})
        self.assertTrue(all(len(value) == 64 and int(value, 16) >= 0 for value in made.values()))


if __name__ == "__main__":
    unittest.main()

"""Runtime provisioning is idempotent and does not expose credential values."""
import base64
import importlib.util
import json
import os
from pathlib import Path
import re
import sys
import unittest
from unittest.mock import MagicMock, patch

spec = importlib.util.spec_from_file_location("provision", Path(__file__).parents[1] / "provision.py")
provision = importlib.util.module_from_spec(spec)
spec.loader.exec_module(provision)
# runtime_keys.py imports provision by name, as it does in the image.
sys.modules.setdefault("provision", provision)
spec = importlib.util.spec_from_file_location("runtime_keys", Path(__file__).parents[1] / "runtime_keys.py")
runtime_keys = importlib.util.module_from_spec(spec)
spec.loader.exec_module(runtime_keys)


class RuntimeTests(unittest.TestCase):
    def test_existing_machine_credentials_and_audit_keys_are_preserved(self):
        store, cognito = MagicMock(), MagicMock()
        store.describe_secret.return_value = {"VersionIdsToStages": {"v1": ["AWSCURRENT"]}}
        names = ("client-machine", "outreach-machine", "client-crypto", "client-nric-index", "case-crypto", "verification", "outreach-audit")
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
        names = ("outreach-machine", "client-crypto", "client-nric-index", "case-crypto", "verification", "outreach-audit")
        for _ in range(2):
            provision.provision_runtime(store, cognito, dict(zip(names, names)), {"outreach-machine": "outreach"}, "pool")
        self.assertEqual(store.put_secret_value.call_count, 6)
        cognito.describe_user_pool_client.assert_called_once_with(UserPoolId="pool", ClientId="outreach")

    def test_notetaker_tokens_are_made_only_while_it_is_on(self):
        store, cognito = MagicMock(), MagicMock()
        store.describe_secret.side_effect = lambda SecretId: {"VersionIdsToStages": {"v1": ["AWSCURRENT"]}} if SecretId.endswith("crypto") or SecretId in ("client-nric-index", "verification", "outreach-audit") else {}
        names = ("client-crypto", "client-nric-index", "case-crypto", "verification", "outreach-audit")
        provision.provision_runtime(store, cognito, dict(zip(names, names)), {}, "pool")
        store.put_secret_value.assert_not_called()
        names += ("notetaker-transcription", "vexa-admin", "notetaker-vexa-key")
        provision.provision_runtime(store, cognito, dict(zip(names, names)), {}, "pool")
        made = {call.kwargs["SecretId"]: call.kwargs["SecretString"] for call in store.put_secret_value.call_args_list}
        # The Vexa key is Vexa's to mint, by the key task beside it.
        self.assertEqual(set(made), {"notetaker-transcription", "vexa-admin"})
        self.assertTrue(all(len(value) == 64 and int(value, 16) >= 0 for value in made.values()))

    def test_the_nric_index_key_is_made_like_the_encryption_key(self):
        store = MagicMock()
        store.describe_secret.return_value = {}
        made = provision.ensure_random_keys(store, {"client-crypto": "arn:crypto", "client-nric-index": "arn:nric"})
        self.assertEqual(made, ["client-crypto", "client-nric-index"])
        values = {call.kwargs["SecretId"]: call.kwargs["SecretString"] for call in store.put_secret_value.call_args_list}
        # Both base64 of 32 random bytes, which Client Management decodes for CRM_CRYPTO_SECRET_KEY and CRM_NRIC_INDEX_KEY.
        for value in values.values():
            self.assertEqual(len(base64.b64decode(value, validate=True)), 32)
        self.assertNotEqual(values["arn:crypto"], values["arn:nric"])

    def test_the_key_list_matches_terraform(self):
        storage = (Path(__file__).resolve().parents[3] / "terraform/environments/dev/storage.tf").read_text()
        listed = re.search(r"generated_runtime_keys = \[([^\]]*)\]", storage).group(1)
        self.assertEqual(set(re.findall(r'"([a-z-]+)"', listed)), set(provision.RANDOM_KEYS))


class RuntimeKeysTaskTests(unittest.TestCase):
    def test_makes_only_missing_keys_and_prints_no_value(self):
        store = MagicMock()
        store.describe_secret.side_effect = lambda SecretId: {} if SecretId == "arn:nric" else {"VersionIdsToStages": {"v1": ["AWSCURRENT"]}}
        environment = {"AWS_REGION": "ap-southeast-1", "RUNTIME_KEYS": json.dumps({"client-crypto": "arn:crypto", "client-nric-index": "arn:nric"})}
        with patch.dict(os.environ, environment), patch.object(runtime_keys.boto3, "client", return_value=store), \
                patch("builtins.print") as printed:
            self.assertEqual(runtime_keys.main(), 0)
        self.assertEqual([call.kwargs["SecretId"] for call in store.put_secret_value.call_args_list], ["arn:nric"])
        value = store.put_secret_value.call_args.kwargs["SecretString"]
        self.assertNotIn(value, " ".join(str(call) for call in printed.call_args_list))

    def test_a_failure_exits_non_zero(self):
        with patch.dict(os.environ, {"AWS_REGION": "ap-southeast-1", "RUNTIME_KEYS": "not json"}), patch("builtins.print"):
            self.assertEqual(runtime_keys.main(), 1)


if __name__ == "__main__":
    unittest.main()

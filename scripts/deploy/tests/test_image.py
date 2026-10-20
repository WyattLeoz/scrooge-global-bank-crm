import importlib.util
from pathlib import Path
import unittest
from unittest.mock import MagicMock, patch
from botocore.exceptions import ClientError

spec = importlib.util.spec_from_file_location('image', Path(__file__).parents[1] / 'image.py')
image = importlib.util.module_from_spec(spec)
spec.loader.exec_module(image)


class ImmutableImageTests(unittest.TestCase):
    def test_published_revision_is_retained(self):
        self.assertTrue(image.exists(MagicMock(), 'service', 'revision'))

    def test_missing_image_can_be_built(self):
        client = MagicMock()
        client.describe_images.side_effect = ClientError({'Error': {'Code': 'ImageNotFoundException'}}, 'DescribeImages')
        self.assertFalse(image.exists(client, 'service', 'revision'))

    def test_access_failure_does_not_masquerade_as_missing_image(self):
        client = MagicMock()
        client.describe_images.side_effect = ClientError({'Error': {'Code': 'AccessDeniedException'}}, 'DescribeImages')
        with self.assertRaises(ClientError):
            image.exists(client, 'service', 'revision')


    def test_lambda_build_uses_single_arm64_platform(self):
        with patch.object(image, "exists", return_value=False), patch.object(image.boto3, "Session"), patch.object(image.subprocess, "run") as run, patch("sys.argv", ["image.py", "prepare", "--image", "registry/service:revision-importer", "--platform", "linux/arm64"]):
            image.main()
            command = run.call_args.args[0]
            self.assertEqual(command[:3], ["docker", "buildx", "build"])
            self.assertIn("--provenance=false", command)
            self.assertEqual(command[command.index("--platform") + 1], "linux/arm64")

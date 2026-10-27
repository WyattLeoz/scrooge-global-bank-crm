"""Non-secret release handoff between CD and Resume in the existing artifact bucket."""
import json
import os
import re

from botocore.exceptions import ClientError

BUCKET = "scrooge-crm-123456789012-frontend-artifacts"
SERVICES = ("user-management", "client-management", "client-request-case-management", "engagement-outreach")


def key():
    branch = os.environ.get("GITHUB_REF_NAME", "main")
    if branch not in {"main", "test/terraform-test"}:
        raise ValueError("Published releases require main or test/terraform-test")
    return f"releases/{branch}/latest.json"


def validate(manifest):
    if manifest.get("version") != 1 or not re.fullmatch(r"[a-f0-9]{40}", manifest.get("revision", "")):
        raise ValueError("Invalid published release manifest")
    artifacts = manifest["artifacts"]
    tags = [artifacts[name] for name in ("tools", "simulator", "frontend")]
    tags += [artifacts["images"][name] for name in (*SERVICES, "lake-exporter")]
    tags += [artifacts["migrations"][name] for name in SERVICES]
    if not all(isinstance(tag, str) and re.fullmatch(r"[a-f0-9]{40}", tag) for tag in tags):
        raise ValueError("Published release requires immutable artifact revisions")
    if not isinstance(manifest.get("run_number"), int) or manifest["run_number"] < 0:
        raise ValueError("Invalid published release run number")


def latest(s3):
    try:
        response = s3.get_object(Bucket=BUCKET, Key=key())
    except ClientError as error:
        if error.response["Error"]["Code"] in {"NoSuchKey", "404", "NotFound"}:
            return None
        raise
    with response["Body"] as body:
        manifest = json.loads(body.read())
    validate(manifest)
    return manifest


def record(s3, revision, artifacts):
    manifest = dict(version=1, revision=revision, artifacts=artifacts,
                    run_number=int(os.environ.get("GITHUB_RUN_NUMBER", "0")))
    validate(manifest)
    previous = latest(s3)
    # Rerunning an older CD job must not replace a newer successful publication.
    if previous and (previous["run_number"] > manifest["run_number"] or
                     (previous["revision"] == revision and previous["artifacts"] == artifacts)):
        return False
    s3.put_object(Bucket=BUCKET, Key=key(), Body=json.dumps(manifest).encode(),
                  ContentType="application/json", CacheControl="no-store")
    return True

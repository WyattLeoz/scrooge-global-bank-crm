"""Resolve immutable, independently versioned delivery artifacts from Git history.

The same resolver is used by CD and manual Apply. No mutable 'latest' tags or
last-successful-run baseline are needed, including after failed/paused releases.
"""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess

import boto3
from botocore.exceptions import ClientError

ROOT = Path(__file__).resolve().parents[2]
SERVICES = ("user-management", "client-management", "client-request-case-management",
            "engagement-outreach", "lake-exporter", "notetaker-transcription")
# Built only once their repositories exist, and without migrations: neither has a database of its own.
OPTIONAL = ("lake-exporter", "notetaker-transcription")
# Changes to the build recipe/runner invalidate every artifact that uses it.
BUILD_INPUTS = ["scripts/deploy/artifacts.py", "scripts/deploy/image.py", ".github/workflows/cd.yml"]


def last_change(revision, paths):
    result = subprocess.run(
        ["git", "log", "-1", "--format=%H", revision, "--", *paths], cwd=ROOT,
        check=True, capture_output=True, text=True).stdout.strip()
    if not re.fullmatch(r"[0-9a-f]{40}", result):
        raise ValueError("Cannot resolve artifact revision; checkout requires full Git history")
    return result


def artifact_specs():
    specs = []
    for service in SERVICES:
        context = f"services/{service}"
        # docker/: the Java images' start-up scripts, such as alb-tls.sh, which makes the HTTPS certificate.
        inputs = ["requirements.txt", "lake_exporter"] if service == "lake-exporter" else ["pom.xml", "src", "docker"]
        paths = [f"{context}/{name}" for name in ["Dockerfile", ".dockerignore", "Dockerfile.dockerignore", *inputs]]
        specs.append(dict(name=service, repository=service, dockerfile=f"{context}/Dockerfile",
                          context=context, service="", suffix="", optional=service in OPTIONAL,
                          paths=paths))
        if service not in OPTIONAL:
            specs.append(dict(name=f"{service}-migration", repository=service,
                              dockerfile="scripts/db/migration.Dockerfile", context=".", service=service,
                              suffix="-migration", optional=False,
                              paths=[f"{context}/src/main/resources/db/migration",
                                     "scripts/db/migration.Dockerfile", "scripts/db/migration.Dockerfile.dockerignore",
                                     "scripts/db/afterMigrate.sql", ".dockerignore"]))
    specs.extend([
        dict(name="database-tools", repository="database-tools", dockerfile="scripts/db/Dockerfile",
             context=".", service="", suffix="", optional=False,
             paths=["scripts/db/Dockerfile", "scripts/db/requirements.txt", "scripts/db/provision.py",
                    "scripts/db/runtime_keys.py", "scripts/db/seed_demo.py", "scripts/db/notetaker_key.py",
                    "scripts/db/Dockerfile.dockerignore",
                    ".dockerignore"]),
        dict(name="core-banking-simulator", repository="core-banking-simulator",
             dockerfile="services/client-management/simulator/Dockerfile",
             context="services/client-management/simulator", service="", suffix="", optional=True,
             paths=[f"services/client-management/simulator/{name}" for name in
                    ["Dockerfile", ".dockerignore", "Dockerfile.dockerignore", "server.py", "live.py", "files.py", "pages.json"]]),
    ])
    return specs


def versions(revision):
    if subprocess.run(["git", "rev-parse", "--is-shallow-repository"], cwd=ROOT,
                      check=True, capture_output=True, text=True).stdout.strip() == "true":
        raise ValueError("Artifact selection requires actions/checkout fetch-depth: 0")
    specs = artifact_specs()
    tags = {spec["name"]: last_change(revision, BUILD_INPUTS + spec["paths"]) for spec in specs}
    return dict(images={name: tags[name] for name in SERVICES},
                migrations={name: tags[f"{name}-migration"] for name in SERVICES if name not in OPTIONAL},
                tools=tags["database-tools"], simulator=tags["core-banking-simulator"],
                frontend=last_change(revision, ["frontend", ".github/workflows/cd.yml", "scripts/deploy/artifacts.py"]))


def missing_images(ecr, release):
    selected, reused, unavailable = [], [], []
    for spec in artifact_specs():
        name = spec["name"]
        if spec["service"]:
            tag = release["migrations"][spec["service"]]
        elif name in release["images"]:
            tag = release["images"][name]
        else:
            tag = release["tools" if name == "database-tools" else "simulator"]
        entry = {key: value for key, value in spec.items() if key not in {"paths", "suffix"}}
        entry["tag"] = tag + spec["suffix"]
        try:
            ecr.describe_images(repositoryName=f"scrooge-crm/{spec['repository']}",
                                imageIds=[{"imageTag": entry["tag"]}])
            reused.append(name)
        except ClientError as error:
            code = error.response["Error"]["Code"]
            if code == "ImageNotFoundException":
                selected.append(entry)
            elif code == "RepositoryNotFoundException" and spec["optional"]:
                unavailable.append(name)
            else:
                raise
    return selected, reused, unavailable


def frontend_missing(s3, bucket, revision):
    try:
        s3.head_object(Bucket=bucket, Key=f"builds/{revision}/index.html")
        return False
    except ClientError as error:
        if error.response["Error"]["Code"] in {"404", "NoSuchKey", "NotFound"}:
            return True
        raise


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--revision", default=os.environ.get("GITHUB_SHA", "HEAD"))
    args = parser.parse_args()
    release = versions(args.revision)
    session = boto3.Session(region_name="ap-southeast-1")
    selected, reused, unavailable = missing_images(session.client("ecr"), release)
    account = session.client("sts").get_caller_identity()["Account"]
    bucket = f"scrooge-crm-{account}-frontend-artifacts"
    frontend = frontend_missing(session.client("s3"), bucket, release["frontend"])
    outputs = dict(images=json.dumps(selected, separators=(",", ":")),
                   frontend=str(frontend).lower(), frontend_revision=release["frontend"], bucket=bucket)
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
        for key, value in outputs.items():
            output.write(f"{key}={value}\n")
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
        summary.write("## Artifact selection\n\n")
        summary.write(f"Build and publish: {', '.join(item['name'] for item in selected) or 'none'}\n\n")
        summary.write(f"Reuse published images: {', '.join(reused) or 'none'}\n\n")
        summary.write(f"Optional repositories unavailable: {', '.join(unavailable) or 'none'}\n\n")
        summary.write(f"Frontend: {'build' if frontend else 'reuse'} `{release['frontend']}`\n")


if __name__ == "__main__":
    main()

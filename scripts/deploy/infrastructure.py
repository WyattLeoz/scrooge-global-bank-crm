"""Validate manual lifecycle requests before AWS access, then run the selected root."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[2]
OPERATIONS = {
    "dev": {"plan", "start", "destroy-plan", "destroy"},
    "foundation": {"plan", "apply", "destroy-plan", "destroy"},
    "security": {"plan", "apply", "destroy-plan", "destroy"},
}


def validate_request(target, operation, revision, ref, reviewed_commit="", confirmation=""):
    if target not in OPERATIONS or operation not in OPERATIONS[target]:
        raise ValueError("Invalid target/operation. Dev uses Start; foundation/security use Apply.")
    if not re.fullmatch(r"[0-9a-f]{40}", revision):
        raise ValueError("A full checkout commit SHA is required")
    if operation in {"apply", "start", "destroy"} and ref != "refs/heads/main":
        raise ValueError("Mutations must run from main")
    if operation in {"apply", "destroy"} and reviewed_commit != revision:
        raise ValueError("Supply the full SHA reviewed in the preceding plan-only run; it must match this checkout")
    if operation == "destroy" and confirmation != f"destroy-{target}":
        raise ValueError(f"Destroy requires typed confirmation destroy-{target}")


def reject_deletions(plan):
    deletions = [change["address"] for change in plan.get("resource_changes", [])
                 if "delete" in change["change"]["actions"]]
    if deletions:
        raise ValueError("Normal persistent Apply cannot delete or replace resources: " + ", ".join(deletions))


def persistent(target, operation):
    def terraform(*args, capture=False):
        return subprocess.run(["terraform", f"-chdir={ROOT / 'terraform' / target}", *args],
                              check=True, text=True, capture_output=capture).stdout

    terraform("init", "-input=false")
    terraform("validate")
    try:
        with tempfile.TemporaryDirectory(prefix="crm-persistent-plan-") as directory:
            saved = str(Path(directory) / "review.tfplan")
            arguments = ["plan", "-input=false", "-no-color", f"-out={saved}"]
            if operation in {"destroy-plan", "destroy"}:
                arguments.append("-destroy")
            terraform(*arguments)
            if operation == "apply":
                # Inspect in memory only. Never log/upload raw JSON, state or saved plans.
                reject_deletions(json.loads(terraform("show", "-json", saved, capture=True)))
            if operation in {"apply", "destroy"}:
                terraform("apply", "-input=false", saved)
    except subprocess.CalledProcessError:
        if operation in {"destroy-plan", "destroy"}:
            print("Persistent teardown may require a final reviewed change removing prevent_destroy. "
                  "Retained data must be handled explicitly. This runner never unlocks or purges resources.", file=sys.stderr)
        raise


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--validate-only", action="store_true")
    args = parser.parse_args()
    target, operation = os.environ.get("TARGET", "dev"), os.environ.get("OPERATION", "plan")
    validate_request(target, operation, os.environ.get("GITHUB_SHA", ""), os.environ.get("GITHUB_REF", ""),
                     os.environ.get("REVIEWED_COMMIT", ""), os.environ.get("CONFIRMATION", ""))
    if args.validate_only:
        return 0
    if target != "dev":
        persistent(target, operation)
        return 0
    command = [sys.executable, str(ROOT / "scripts/deploy/environment.py"), operation,
               "--confirm", os.environ.get("CONFIRMATION", ""),
               "--model-image", os.environ.get("MODEL_IMAGE", ""),
               "--model-key", os.environ.get("MODEL_KEY", ""),
               "--ses-sender-identity", os.environ.get("SES_SENDER", ""),
               "--ses-test-recipient", os.environ.get("SES_RECIPIENT", "")]
    for variable, flag in (("COPILOT", "--enable-copilot"), ("MODEL", "--enable-model")):
        if os.environ.get(variable) == "true":
            command.append(flag)
    subprocess.run(command, check=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())

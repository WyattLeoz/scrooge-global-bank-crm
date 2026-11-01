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
    "dev": {"plan", "apply", "destroy-plan", "destroy", "pause", "resume"},
    "foundation": {"plan", "apply", "destroy-plan", "destroy"},
    "security": {"plan", "apply", "destroy-plan", "destroy"},
}


def validate_request(target, operation, revision, ref, confirmation=""):
    if target not in OPERATIONS or operation not in OPERATIONS[target]:
        raise ValueError("Invalid target/operation. Choose plan, apply, destroy-plan or destroy (dev also pause or resume).")
    if not re.fullmatch(r"[0-9a-f]{40}", revision):
        raise ValueError("A full checkout commit SHA is required")
    if operation in {"apply", "destroy", "pause", "resume"}:
        allowed_refs = {"refs/heads/main"}
        if target == "dev":
            allowed_refs.add("refs/heads/test/terraform-test")
        if ref not in allowed_refs:
            raise ValueError("Dev mutations require main or test/terraform-test; persistent mutations require main")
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
                     os.environ.get("CONFIRMATION", ""))
    if args.validate_only:
        return 0
    if target != "dev":
        persistent(target, operation)
        return 0
    command = [sys.executable, str(ROOT / "scripts/deploy/environment.py"), "start" if operation == "apply" else operation,
               "--confirm", os.environ.get("CONFIRMATION", "")]
    for variable, flag in (("GMAIL", "--enable-gmail"), ("LAKE", "--enable-lake"), ("SIMULATOR", "--enable-transaction-simulator"),
                           ("NOTETAKER", "--enable-notetaker")):
        if os.environ.get(variable) == "true":
            command.append(flag)
    if os.environ.get("OUTREACH_SYNC") in {"true", "false"}:
        command.append("--enable-outreach-sync" if os.environ["OUTREACH_SYNC"] == "true" else "--no-enable-outreach-sync")
    subprocess.run(command, check=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())

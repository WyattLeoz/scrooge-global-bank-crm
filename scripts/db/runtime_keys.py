"""Make any missing random runtime key, and nothing else.

Runs as its own ECS task on every Deploy and Resume, before migrations, the seed or a rollout start a
task whose secrets include a key a release has just added (as client-nric-index was). Start's setup task
(provision.py) makes the same keys, but it also resets database logins, so deploys never run it. A key
that already has a value is never changed, and no value is ever printed.
"""
import json
import os
import sys

import boto3

from provision import ensure_random_keys


def main():
    try:
        runtime = json.loads(os.environ["RUNTIME_KEYS"])
        store = boto3.client("secretsmanager", region_name=os.environ["AWS_REGION"])
        made = ensure_random_keys(store, runtime)
    except Exception as error:
        print(f"Runtime keys were not checked ({type(error).__name__}).", file=sys.stderr)
        return 1
    print(f"Runtime keys: {', '.join(made) + ' made' if made else 'all present'}.", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())

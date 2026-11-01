"""Give the case service its own Vexa key.

Runs beside Vexa in its ECS task (terraform/environments/dev/notetaker.tf), because Vexa's admin API
answers on localhost only. Each time Vexa starts, it checks the key the case service already has.
Only when that key is missing or no longer works, as on a new Vexa database, does it mint one, store
it and restart the case service so its tasks read it. It never prints the key or the admin token.
"""
import json
import os
import sys
import time
import urllib.error
import urllib.request

import boto3

ADMIN = "http://127.0.0.1:8001"
GATEWAY = "http://127.0.0.1:8056"
USER = {"email": "case-service@scrooge-crm.invalid", "name": "Scrooge CRM case service", "max_concurrent_bots": 3}


def call(method, url, headers=None, body=None):
    request = urllib.request.Request(url, method=method, data=json.dumps(body).encode() if body is not None else None,
                                     headers={"Content-Type": "application/json", **(headers or {})})
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return response.status, json.loads(response.read() or b"null")
    except urllib.error.HTTPError as error:
        return error.code, None


def wait_for_admin(attempts=60, delay=5):
    for _ in range(attempts):
        try:
            if call("GET", f"{ADMIN}/health")[0] == 200:
                return
        except OSError:
            pass
        time.sleep(delay)
    raise RuntimeError("Vexa's admin API did not answer")


def works(key):
    return call("GET", f"{GATEWAY}/bots/status", {"X-API-Key": key})[0] == 200


def mint(admin_token):
    headers = {"X-Admin-API-Key": admin_token}
    # Finds the user when it exists: Vexa matches the email and returns the oldest account.
    status, user = call("POST", f"{ADMIN}/admin/users", headers, USER)
    if status not in (200, 201):
        raise RuntimeError(f"Vexa refused the case service's user ({status})")
    status, token = call("POST", f"{ADMIN}/admin/users/{user['id']}/tokens", headers,
                         {"scopes": ["bot", "tx"], "name": "scrooge-crm-case-service"})
    if status != 201:
        raise RuntimeError(f"Vexa refused a key for the case service ({status})")
    return token["token"]


def main():
    session = boto3.Session(region_name=os.environ["AWS_REGION"])
    secrets, ecs = session.client("secretsmanager"), session.client("ecs")
    try:
        wait_for_admin()
        current = secrets.get_secret_value(SecretId=os.environ["KEY_SECRET_ID"])["SecretString"]
        if works(current):
            print("The case service's Vexa key works; nothing to do.", flush=True)
            return 0
        secrets.put_secret_value(SecretId=os.environ["KEY_SECRET_ID"], SecretString=mint(os.environ["ADMIN_API_TOKEN"]))
        ecs.update_service(cluster=os.environ["CLUSTER"], service=os.environ["CASE_SERVICE"], forceNewDeployment=True)
        print("Stored a new Vexa key for the case service and restarted it.", flush=True)
        return 0
    except RuntimeError as error:
        print(f"The case service's Vexa key was not set up: {error}", file=sys.stderr, flush=True)
        return 1
    except Exception as error:
        # Other errors' text could carry a key. Print only their kind.
        print(f"The case service's Vexa key was not set up ({type(error).__name__}).", file=sys.stderr, flush=True)
        return 1


if __name__ == "__main__":
    sys.exit(main())

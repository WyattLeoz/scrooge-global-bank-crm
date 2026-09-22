#!/usr/bin/env python3
"""Regenerate the executable route inventory from the checked-in OpenAPI contracts."""

import json
import hashlib
import re
import shlex

from local_crm import ROOT, _operations

VARIABLES = {
    "userId": "USER_ID", "clientId": "CLIENT_ID", "accountId": "ACCOUNT_ID",
    "transitionId": "TRANSITION_ID", "eventId": "EVENT_ID", "requestId": "REQUEST_ID",
    "reservationId": "RESERVATION_ID",
}


def internal_operations():
    return [op for op in _operations(True) if op["internal"]]


def command(op, internal=False):
    service, route, method = op["service"], op["path"], op["method"]
    route = re.sub(r"\{([^}]+)\}", lambda match: "${" + VARIABLES.get(match[1], match[1].upper()) + "}", route)
    token = "${TOKEN}" if not internal else "${" + (
        "USER_MACHINE_TOKEN" if service == "user" else
        "CLIENT_MACHINE_TOKEN" if service == "client" and "agent-assignment" not in route else
        "PROMOTION_MACHINE_TOKEN" if service == "client" else "ACCOUNT_MACHINE_TOKEN") + "}"
    parts = [f'curl -i -X {method} "http://localhost:9090/{service}{route}"',
             f'-H "Authorization: Bearer {token}"']
    if not internal:
        parts.append('-H "X-CRM-User-Initiated: true"')
    for field in op.get("parameters", []):
        if field["in"] == "header" and field["default"] is not None:
            parts.append(f'-H "{field["name"]}: {field["default"]}"')
    if method in ("POST", "PUT", "PATCH", "DELETE"):
        key = hashlib.sha256(f"{service}:{method}:{route}".encode()).hexdigest()[:16]
        parts.append(f'-H "Idempotency-Key: local-guide-{key}"')
    if op["example"] is not None:
        parts.extend(['-H "Content-Type: application/json"',
                      '--data ' + shlex.quote(json.dumps(op["example"], separators=(",", ":")))])
    return " \\\n  ".join(parts)


def main():
    lines = ["# Local CRM API examples", "",
             "These commands target the running [local lab](LOCAL_TESTING.md). Set IDs from earlier responses and edit request bodies for your scenario. Change the idempotency key when sending a new mutation. The role token determines which public operations are allowed. A failed authorization or validation response is still useful for testing the error state.", "",
             "```sh", "TOKEN=$(curl -fsS 'http://localhost:9090/lab/token?role=root' | python3 -c 'import json,sys; print(json.load(sys.stdin)[\"access_token\"])')",
             "USER_ID=00000000-0000-4000-8000-000000000003", "CLIENT_ID=11111111-1111-4111-8111-111111111111", "ACCOUNT_ID=11111111-1111-4111-8111-111111111111", "TRANSITION_ID=11111111-1111-4111-8111-111111111111", "EVENT_ID=11111111-1111-4111-8111-111111111111", "REQUEST_ID=11111111-1111-4111-8111-111111111111", "RESERVATION_ID=11111111-1111-4111-8111-111111111111", "```", "",
             "## Public operations", "",
             "All public operations also appear as forms in the browser workbench. Commands below include every public operation in the three versioned OpenAPI contracts.", ""]
    for op in _operations():
        lines.extend([f'### {op["service"].title()} · {op["name"]}', "", "```sh", command(op), "```", ""])
    lines.extend(["## Internal service contracts", "",
                  "These routes require machine tokens. In the browser they are on the **Internal contracts** page, which requests the machine token for you. From a shell, request the corresponding local client credential and scope:", "", "```sh"])
    for variable, client, secret, scope in (
        ("USER_MACHINE_TOKEN", "local-client-machine", "local-client-secret", "user-management/authorization.check user-management/audit-events.write user-management/audit-events.read"),
        ("CLIENT_MACHINE_TOKEN", "local-account-machine", "local-account-secret", "client-management/internal.access"),
        ("PROMOTION_MACHINE_TOKEN", "local-user-machine", "local-user-secret", "client-management/internal.access"),
        ("ACCOUNT_MACHINE_TOKEN", "local-client-machine", "local-client-secret", "account-management/internal.access"),
    ):
        lines.append(f'{variable}=$(curl -fsS -u {shlex.quote(client + ":" + secret)} -d {shlex.quote("grant_type=client_credentials&scope=" + scope)} http://localhost:9090/oauth2/token | python3 -c \'import json,sys; print(json.load(sys.stdin)["access_token"])\')')
    lines.extend(["```", ""])
    for op in internal_operations():
        lines.extend([f'### {op["service"].title()} · {op["name"]}', "", "```sh", command(op, True), "```", ""])
    (ROOT / "LOCAL_API_EXAMPLES.md").write_text("\n".join(lines))


if __name__ == "__main__":
    main()

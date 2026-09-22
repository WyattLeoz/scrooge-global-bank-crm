#!/usr/bin/env python3
"""Exercise the local three-service journey without resetting existing data."""

import json
import base64
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

BASE = "http://localhost:9090"


def request(method, path, token=None, body=None, key=None):
    data = None if body is None else json.dumps(body).encode()
    headers = {"X-CRM-User-Initiated": "true"}
    if token:
        headers["Authorization"] = "Bearer " + token
    if data is not None:
        headers["Content-Type"] = "application/json"
    if key:
        headers["Idempotency-Key"] = key
    req = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
    try:
        response = urllib.request.urlopen(req, timeout=10)
    except urllib.error.HTTPError as error:
        response = error
    raw = response.read().decode()
    try:
        payload = json.loads(raw) if raw else None
    except json.JSONDecodeError:
        payload = raw
    print(method, path, response.status, flush=True)
    if response.status >= 400:
        print(json.dumps(payload, indent=2), flush=True)
    return response.status, payload


def role(name):
    status, payload = request("GET", "/lab/token?role=" + name)
    assert status == 200, payload
    return payload["access_token"]


def expect(status, expected, payload):
    assert status == expected, f"expected {expected}, got {status}: {payload}"


def retry_unavailable(method, path, token, body=None, key=None):
    for attempt in range(4):
        status, payload = request(method, path, token, body, key)
        if status != 503:
            return status, payload
        time.sleep(0.3 * (attempt + 1))
    return status, payload


def machine_token(client_id, secret, scope):
    credentials = base64.b64encode(f"{client_id}:{secret}".encode()).decode()
    req = urllib.request.Request(BASE + "/oauth2/token",
        data=("grant_type=client_credentials&scope=" + urllib.parse.quote(scope)).encode(),
        headers={"Authorization": "Basic " + credentials,
                 "Content-Type": "application/x-www-form-urlencoded"}, method="POST")
    with urllib.request.urlopen(req, timeout=10) as response:
        return json.load(response)["access_token"]


def main():
    root = role("root")
    agent = role("agent")
    status, payload = request("GET", "/user/api/v1/me", root)
    expect(status, 200, payload)
    status, payload = request("GET", "/user/api/v1/me", agent)
    expect(status, 200, payload)
    status, payload = retry_unavailable("GET", "/client/api/v1/clients", agent)
    expect(status, 200, payload)

    nonce = uuid.uuid4().hex[:8]
    digits = str(int(time.time() * 1_000_000) % 10_000_000).zfill(7)
    status, payload = retry_unavailable("POST", "/client/api/v1/clients", agent, {
        "firstName": "Local", "lastName": "Customer", "dateOfBirth": "1990-01-15",
        "gender": "Female", "email": f"client-{nonce}@example.test", "phoneNumber": "+658" + digits,
        "address": "10 Marina Boulevard", "city": "Singapore", "state": "Singapore",
        "country": "Singapore", "postalCode": "018983"})
    expect(status, 201, payload)
    client_id = payload["clientId"]
    status, payload = request("POST", f"/client/api/v1/clients/{client_id}/verify", agent)
    expect(status, 200, payload)

    agent_id = "00000000-0000-4000-8000-000000000003"
    status, transition = request("POST", f"/user/api/v1/users/{agent_id}/promotion-transitions",
                                 root, key="smoke-promotion-" + nonce)
    expect(status, 202, transition)
    assert transition["status"] == "BLOCKED", transition
    transition_id = transition["transitionId"]
    user_machine = machine_token("local-user-machine", "local-user-secret", "client-management/internal.access")
    status, block = request("GET", f"/client/internal/v1/agent-assignment-transitions/{transition_id}", user_machine)
    expect(status, 200, block)
    assert block["remainingAssignmentCount"] >= 1, block

    status, payload = retry_unavailable("POST", "/account/api/v1/accounts", agent, {
        "clientId": client_id, "accountType": "Savings", "accountStatus": "Pending",
        "openingDate": "2026-09-12", "initialDeposit": 1250.5,
        "currency": "SGD", "branchId": "SG-CBD-01"}, key="smoke-account-" + nonce)
    expect(status, 201, payload)
    account_id = payload["accountId"]
    status, payload = request("GET", f"/account/api/v1/accounts/{account_id}", agent)
    expect(status, 200, payload)
    status, payload = retry_unavailable("DELETE", f"/client/api/v1/clients/{client_id}", agent)
    expect(status, 409, payload)
    status, payload = request("DELETE", f"/account/api/v1/accounts/{account_id}", agent,
                              key="smoke-account-delete-" + nonce)
    expect(status, 204, payload)
    for attempt in range(20):
        status, payload = retry_unavailable("DELETE", f"/client/api/v1/clients/{client_id}", agent)
        if status != 409:
            break
        time.sleep(0.3 * (attempt + 1))
    expect(status, 204, payload)
    status, block = request("GET", f"/client/internal/v1/agent-assignment-transitions/{transition_id}", user_machine)
    expect(status, 200, block)
    assert block["remainingAssignmentCount"] == 0, block
    status, payload = request("DELETE", f"/user/api/v1/users/{agent_id}/promotion-transitions/{transition_id}", root)
    expect(status, 200, payload)
    print("Local CRM smoke journey passed", flush=True)


if __name__ == "__main__":
    main()

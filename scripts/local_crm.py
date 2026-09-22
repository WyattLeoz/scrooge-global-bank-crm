#!/usr/bin/env python3
"""Run the loopback-only integrated CRM lab. Python 3.11+, PyYAML, cryptography."""

from __future__ import annotations

import argparse
import base64
import json
import os
from pathlib import Path
import signal
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ROOT = Path(__file__).resolve().parents[1]
STATE = ROOT / ".local-crm"
COMPOSE = ROOT / "scripts/local-crm-compose.yml"
ISSUER = "http://localhost:9090"
SERVICES = {"user": 8080, "client": 8081, "account": 8082}
PEOPLE = {
    "root": "00000000-0000-4000-8000-000000000001",
    "admin": "00000000-0000-4000-8000-000000000002",
    "agent": "00000000-0000-4000-8000-000000000003",
}
MACHINES = {
    "local-client-machine": ("local-client-secret", {
        "user-management/authorization.check", "user-management/audit-events.write",
        "user-management/audit-events.read", "account-management/internal.access"}),
    "local-account-machine": ("local-account-secret", {
        "user-management/authorization.check", "user-management/audit-events.write",
        "client-management/internal.access"}),
    "local-user-machine": ("local-user-secret", {"client-management/internal.access"}),
}
# Which local machine client normally calls each internal route; first prefix match wins.
INTERNAL_CALLERS = [
    ("user", "/internal/v1/authorization-checks", "local-client-machine", "user-management/authorization.check"),
    ("user", "/internal/v1/audit-events", "local-client-machine", "user-management/audit-events.write"),
    ("user", "/internal/v1/clients/", "local-client-machine", "user-management/audit-events.read"),
    ("client", "/internal/v1/agent-assignment-transitions", "local-user-machine", "client-management/internal.access"),
    ("client", "/internal/v1/", "local-account-machine", "client-management/internal.access"),
    ("account", "/internal/v1/", "local-client-machine", "account-management/internal.access"),
]
# Implemented by Client Management but absent from its OpenAPI contract.
PROMOTION_BLOCK_OPERATIONS = [
    {"service": "client", "method": "POST", "path": "/internal/v1/agent-assignment-transitions",
     "name": "Block new assignments during promotion", "description": "",
     "example": {"transitionId": "00000000-0000-4000-8000-000000000099", "agentUserId": PEOPLE["agent"]}},
    {"service": "client", "method": "GET", "path": "/internal/v1/agent-assignment-transitions/{transitionId}",
     "name": "Read promotion assignment count", "description": "", "example": None},
    {"service": "client", "method": "DELETE", "path": "/internal/v1/agent-assignment-transitions/{transitionId}",
     "name": "Release promotion assignment block", "description": "", "example": {"agentUserId": PEOPLE["agent"]}},
]
# Bodies the contract examples cannot express: a Client Management audit event must name a client.
CURATED_EXAMPLES = {
    ("user", "POST", "/internal/v1/audit-events"): {
        "schemaVersion": 1, "eventId": "00000000-0000-4000-8000-0000000000a1", "idempotencyKey": "local-studio-audit-1",
        "legalEntityId": "SG-LOCAL", "correlationId": "local-studio", "actorId": PEOPLE["agent"],
        "clientId": "00000000-0000-4000-8000-0000000000c1", "action": "CLIENT_READ", "outcome": "SUCCEEDED",
        "occurredAt": "2026-09-12T08:00:00Z"},
}
# Headers the workbench always sets itself, so they are not offered as fields.
MANAGED_HEADERS = {"authorization", "idempotency-key", "x-crm-user-initiated", "x-correlation-id", "content-type"}


def _crypto():
    try:
        from cryptography.hazmat.primitives import hashes, serialization
        from cryptography.hazmat.primitives.asymmetric import padding, rsa
        return hashes, serialization, padding, rsa
    except ImportError as exc:
        raise SystemExit("Install local lab dependencies: python3 -m pip install -r scripts/local-crm-requirements.txt") from exc


def _key():
    hashes, serialization, padding, rsa = _crypto()
    STATE.mkdir(exist_ok=True)
    path = STATE / "issuer.pem"
    if path.exists():
        return serialization.load_pem_private_key(path.read_bytes(), password=None)
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    path.write_bytes(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                       serialization.NoEncryption()))
    path.chmod(0o600)
    return key


def _b64(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _jwt(key, client_id: str, subject: str, scope: str, human: bool) -> str:
    hashes, serialization, padding, rsa = _crypto()
    now = int(time.time())
    claims = {
        "iss": ISSUER, "sub": subject, "client_id": client_id, "token_use": "access",
        "scope": scope, "iat": now, "exp": now + 3600, "auth_time": now,
        "origin_jti": str(uuid.uuid4()), "jti": str(uuid.uuid4()),
    }
    if human:
        claims["custom:legal_entity_id"] = "SG-LOCAL"
    header = {"alg": "RS256", "typ": "JWT", "kid": "local-crm-1"}
    message = ".".join(_b64(json.dumps(part, separators=(",", ":")).encode()) for part in (header, claims))
    signature = key.sign(message.encode(), padding.PKCS1v15(), hashes.SHA256())
    return message + "." + _b64(signature)


def _operations(include_internal=False):
    try:
        import yaml
    except ImportError as exc:
        raise SystemExit("Install local lab dependencies: python3 -m pip install -r scripts/local-crm-requirements.txt") from exc
    sources = {
        "user": ROOT / "services/user-management/openapi/user-management-v1.yaml",
        "client": ROOT / "services/client-management/openapi/client-management-v1.json",
        "account": ROOT / "services/account-mgmt/openapi/account-management.yaml",
    }
    result = []
    for service, path in sources.items():
        spec = json.loads(path.read_text()) if path.suffix == ".json" else yaml.safe_load(path.read_text())
        schemas = spec.get("components", {}).get("schemas", {})

        def example(schema):
            if "$ref" in schema:
                return example(schemas.get(schema["$ref"].split("/")[-1], {}))
            if "example" in schema:
                return schema["example"]
            if schema.get("examples"):
                return schema["examples"][0]
            if "const" in schema:
                return schema["const"]
            if schema.get("enum"):
                return schema["enum"][0]
            if schema.get("type") == "object":
                return {name: example(value) for name, value in schema.get("properties", {}).items()
                        if name in schema.get("required", []) or "example" in value}
            if schema.get("type") == "array":
                return [example(schema.get("items", {}))]
            if schema.get("format") == "uuid":
                return PEOPLE["agent"]
            if schema.get("format") == "email":
                return "test@scrooge.local"
            if schema.get("format") == "date":
                return "2026-09-12"
            if schema.get("format") == "date-time":
                return "2026-09-12T08:00:00Z"
            if schema.get("type") == "integer":
                return 0
            if schema.get("type") == "number":
                return 1250.5
            if schema.get("type") == "boolean":
                return True
            return "example"

        shared_parameters = spec.get("components", {}).get("parameters", {})

        def parameter(value):
            if "$ref" in value:
                return shared_parameters.get(value["$ref"].split("/")[-1], {})
            return value

        for route, methods in spec.get("paths", {}).items():
            if not route.startswith("/api/") and not (include_internal and route.startswith("/internal/")):
                continue
            for method, info in methods.items():
                if method.upper() not in ("GET", "POST", "PUT", "PATCH", "DELETE"):
                    continue
                body = info.get("requestBody", {}).get("content", {})
                body_schema = next((content.get("schema", {}) for content in body.values()), None)
                fields = []
                for raw in methods.get("parameters", []) + info.get("parameters", []):
                    value = parameter(raw)
                    if value.get("in") not in ("query", "header"):
                        continue
                    if value.get("in") == "header" and value["name"].lower() in MANAGED_HEADERS:
                        continue
                    schema = value.get("schema", {})
                    fields.append({"name": value["name"], "in": value["in"], "required": bool(value.get("required")),
                                   "enum": schema.get("enum"), "description": value.get("description", ""),
                                   "default": _local_value(value["name"], value.get("example", schema.get("example")))})
                result.append({"service": service, "method": method.upper(), "path": route,
                               "name": info.get("summary") or info.get("operationId") or route,
                               "description": info.get("description", ""),
                               "parameters": fields,
                               "example": CURATED_EXAMPLES.get((service, method.upper(), route),
                                                               _localize(example(body_schema)) if body_schema else None)})
    if include_internal:
        result.extend(dict(op, parameters=[]) for op in PROMOTION_BLOCK_OPERATIONS)
    for op in result:
        op["internal"] = op["path"].startswith("/internal/")
        if op["internal"]:
            op["caller"] = next({"clientId": client, "scope": scope} for service, prefix, client, scope in INTERNAL_CALLERS
                                if op["service"] == service and op["path"].startswith(prefix))
    return result


def _local_value(name, value):
    """Replace contract examples with values that exist in the seeded local lab."""
    lowered = name.lower().replace("-", "").replace("_", "")
    if lowered in ("legalentityid", "xlegalentityid"):
        return "SG-LOCAL"
    if lowered in ("requestingactorid", "agentuserid", "actorid"):
        return PEOPLE["agent"]
    return value


def _localize(value):
    if isinstance(value, dict):
        return {key: _local_value(key, _localize(item)) for key, item in value.items()}
    if isinstance(value, list):
        return [_localize(item) for item in value]
    return value


class LabHandler(BaseHTTPRequestHandler):
    key = None

    def log_message(self, format, *args):
        sys.stderr.write("[lab] " + format % args + "\n")

    def send_json(self, status, value):
        data = json.dumps(value).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        route = urllib.parse.urlsplit(self.path).path
        if route in ("/.well-known/openid-configuration", "/.well-known/oauth-authorization-server"):
            return self.send_json(200, {"issuer": ISSUER, "jwks_uri": ISSUER + "/.well-known/jwks.json",
                                        "token_endpoint": ISSUER + "/oauth2/token",
                                        "id_token_signing_alg_values_supported": ["RS256"]})
        if route == "/.well-known/jwks.json":
            numbers = self.key.public_key().public_numbers()
            return self.send_json(200, {"keys": [{"kty": "RSA", "kid": "local-crm-1", "alg": "RS256",
                                                  "use": "sig", "n": _b64(numbers.n.to_bytes((numbers.n.bit_length()+7)//8, "big")),
                                                  "e": _b64(numbers.e.to_bytes((numbers.e.bit_length()+7)//8, "big"))}]})
        if route == "/lab/operations":
            return self.send_json(200, _operations(include_internal=True))
        if route == "/lab/people":
            return self.send_json(200, PEOPLE)
        if route == "/lab/machines":
            return self.send_json(200, [{"clientId": client, "secret": secret, "scopes": sorted(scopes)}
                                        for client, (secret, scopes) in MACHINES.items()])
        if route == "/lab/pending-users":
            status, users = _service_call("user", "GET", "/api/v1/users?size=100", _jwt(
                self.key, "local-human", PEOPLE["root"], "", True))
            if status != 200:
                return self.send_json(status, users)
            return self.send_json(200, [{"id": user["id"], "email": user["email"], "role": user["role"]}
                                        for user in users.get("items", []) if user.get("status") == "PENDING"])
        if route == "/lab/token":
            params = urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)
            role = params.get("role", [""])[0]
            invited_id = params.get("userId", [""])[0]
            if invited_id:
                try:
                    subject = str(uuid.UUID(invited_id))
                except ValueError:
                    return self.send_json(400, {"error": "invalid local user ID"})
                role = "invited"
            elif role in PEOPLE:
                subject = PEOPLE[role]
            else:
                return self.send_json(400, {"error": "unknown local role"})
            scopes = "client-management/clients.read client-management/clients.write accounts.read accounts.write"
            return self.send_json(200, {"access_token": _jwt(self.key, "local-human", subject, scopes, True),
                                        "role": role, "userId": subject})
        if route == "/lab/status":
            pids = _pids()
            return self.send_json(200, {name: "up" if _healthy(name) else "starting" if name in pids else "down"
                                        for name in SERVICES})
        if route == "/":
            route = "/index.html"
        if route in ("/index.html", "/app.css", "/app.js"):
            path = ROOT / "scripts/local-ui" / route.lstrip("/")
            data = path.read_bytes()
            content_type = {".html": "text/html", ".css": "text/css", ".js": "text/javascript"}[path.suffix]
            self.send_response(200)
            self.send_header("Content-Type", content_type + "; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            return self.wfile.write(data)
        return self._proxy(route)

    def do_POST(self):
        route = urllib.parse.urlsplit(self.path).path
        if route == "/oauth2/token":
            try:
                auth = self.headers.get("Authorization", "")
                if not auth.startswith("Basic "):
                    raise ValueError("Basic client authentication required")
                client_id, secret = base64.b64decode(auth[6:]).decode().split(":", 1)
                configured_secret, allowed = MACHINES[client_id]
                if secret != configured_secret:
                    raise ValueError("invalid client")
                form = urllib.parse.parse_qs(self.rfile.read(int(self.headers.get("Content-Length", "0"))).decode())
                if form.get("grant_type") != ["client_credentials"]:
                    raise ValueError("unsupported grant")
                requested = set(form.get("scope", [""])[0].split()) or allowed
                if not requested.issubset(allowed):
                    raise ValueError("scope not allowed")
                return self.send_json(200, {"access_token": _jwt(self.key, client_id, "machine:" + client_id,
                                                        " ".join(sorted(requested)), False),
                                            "token_type": "Bearer", "expires_in": 3600,
                                            "scope": " ".join(sorted(requested))})
            except (ValueError, KeyError, UnicodeError) as exc:
                return self.send_json(401, {"error": "invalid_client", "error_description": str(exc)})
        parts = route.strip("/").split("/")
        if parts[:2] == ["lab", "services"] and len(parts) == 4 and parts[2] in SERVICES:
            if parts[3] == "stop":
                return self.send_json(200, {"service": parts[2], "state": _stop_service(parts[2])})
            if parts[3] == "start":
                return self.send_json(202, {"service": parts[2], "state": _start_service(parts[2])})
        if parts[:2] == ["lab", "users"] and len(parts) == 4 and parts[3] == "credential-setup":
            try:
                user_id = str(uuid.UUID(parts[2]))
            except ValueError:
                return self.send_json(400, {"error": "invalid local user ID"})
            # The invitation's identity profile is created by an asynchronous dispatcher, so a
            # just-invited user can briefly have no profile to update.
            deadline = time.monotonic() + 15
            while True:
                status, body = _service_call("user", "POST", f"/api/v1/local-test/identities/{user_id}/credential-setup",
                                             _jwt(self.key, "local-human", PEOPLE["root"], "", True))
                if status != 404 or time.monotonic() > deadline:
                    break
                time.sleep(1)
            return self.send_json(200 if status == 204 else status,
                                  {"userId": user_id, "credentialSetup": status == 204} if status in (204, 404)
                                  else body)
        return self._proxy(route)

    def do_PUT(self):
        self._proxy(urllib.parse.urlsplit(self.path).path)

    def do_PATCH(self):
        self._proxy(urllib.parse.urlsplit(self.path).path)

    def do_DELETE(self):
        self._proxy(urllib.parse.urlsplit(self.path).path)

    def _proxy(self, route):
        parts = route.split("/", 2)
        if len(parts) < 3 or parts[1] not in SERVICES:
            return self.send_json(404, {"error": "unknown route"})
        target = f"http://127.0.0.1:{SERVICES[parts[1]]}/{parts[2]}"
        query = urllib.parse.urlsplit(self.path).query
        if query:
            target += "?" + query
        length = int(self.headers.get("Content-Length", "0"))
        data = self.rfile.read(length) if length else None
        headers = {name: value for name, value in self.headers.items()
                   if name.lower() in ("authorization", "content-type", "idempotency-key",
                                       "x-correlation-id", "x-crm-user-initiated", "if-match",
                                       "x-legal-entity-id")}
        request = urllib.request.Request(target, data=data, headers=headers, method=self.command)
        try:
            response = urllib.request.urlopen(request, timeout=15)
        except urllib.error.HTTPError as exc:
            response = exc
        except Exception:
            return self.send_json(503, {"error": "service unavailable"})
        body = response.read()
        self.send_response(response.status)
        self.send_header("Content-Type", response.headers.get("Content-Type", "application/json"))
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)


def _run(command, **kwargs):
    print("+", " ".join(map(str, command)), flush=True)
    return subprocess.run(command, check=True, **kwargs)


def _java_home():
    candidates = [os.environ.get("JAVA_HOME"), "/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home"]
    for candidate in candidates:
        if candidate and (Path(candidate) / "bin/java").exists():
            output = subprocess.run([str(Path(candidate) / "bin/java"), "-version"], capture_output=True, text=True)
            if 'version "25' in output.stderr:
                return candidate
    raise SystemExit("Java 25 is required. Set JAVA_HOME to a Java 25 installation.")


def _wait(url, name, seconds=90):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        try:
            with urllib.request.urlopen(url, timeout=2) as response:
                if response.status == 200:
                    return
        except Exception:
            pass
        time.sleep(1)
    raise SystemExit(f"{name} did not become ready; inspect .local-crm/{name}.log")


def _table():
    prefix = ["docker", "compose", "-f", str(COMPOSE), "exec", "-T", "dynamodb", "awslocal", "dynamodb"]
    exists = subprocess.run(prefix + ["describe-table", "--table-name", "crm-local-audit"], capture_output=True)
    if exists.returncode == 0:
        return
    attrs = [{"AttributeName": name, "AttributeType": "S"} for name in
             ("event_id", "audit_list_partition", "audit_list_sort", "source_resource_partition", "source_resource_sort")]
    gsis = [
        {"IndexName": "audit-list-by-occurred-at", "KeySchema": [
            {"AttributeName": "audit_list_partition", "KeyType": "HASH"},
            {"AttributeName": "audit_list_sort", "KeyType": "RANGE"}],
         "Projection": {"ProjectionType": "INCLUDE", "NonKeyAttributes": ["source_service", "legal_entity_id",
             "actor_id", "user_id", "client_id", "account_id", "action", "outcome", "reason_code",
             "occurred_at", "correlation_id"]}},
        {"IndexName": "audit-by-source-resource", "KeySchema": [
            {"AttributeName": "source_resource_partition", "KeyType": "HASH"},
            {"AttributeName": "source_resource_sort", "KeyType": "RANGE"}],
         "Projection": {"ProjectionType": "ALL"}},
    ]
    _run(prefix + ["create-table", "--table-name", "crm-local-audit", "--attribute-definitions", json.dumps(attrs),
                   "--key-schema", json.dumps([{"AttributeName": "event_id", "KeyType": "HASH"}]),
                   "--global-secondary-indexes", json.dumps(gsis), "--billing-mode", "PAY_PER_REQUEST"],
         stdout=subprocess.DEVNULL)


APPS = {"user": ("services/user-management", ["mvn"]),
        "client": ("services/client-management", ["mvn"]),
        "account": ("services/account-mgmt", ["./mvnw"])}
SERVICE_ENV = {
    "user": {"DB_URL": "jdbc:postgresql://127.0.0.1:5540/user_management",
             "DB_USERNAME": "local_user", "DB_PASSWORD": "local-only",
             "COGNITO_ISSUER_URI": ISSUER, "COGNITO_HUMAN_CLIENT_ID": "local-human",
             "COGNITO_CLIENT_SERVICE_CLIENT_ID": "local-client-machine",
             "COGNITO_ACCOUNT_SERVICE_CLIENT_ID": "local-account-machine",
             "COGNITO_TRANSACTION_SERVICE_CLIENT_ID": "local-transaction-machine",
             "AUDIT_TABLE_NAME": "crm-local-audit", "LEGAL_ENTITY_ID": "SG-LOCAL",
             "COGNITO_USER_POOL_ID": "us-east-1_Local",
             "VERIFICATION_SECRET_ID": "local-only",
             "NOTIFICATION_SENDER_ADDRESS": "no-reply@scrooge.local"},
    "client": {"DB_URL": "jdbc:postgresql://127.0.0.1:5541/client_management",
               "DB_USERNAME": "local_client", "DB_PASSWORD": "local-only",
               "CRM_COGNITO_ISSUER_URI": ISSUER,
               "CRM_COGNITO_JWK_SET_URI": ISSUER + "/.well-known/jwks.json",
               "CRM_COGNITO_ALLOWED_CLIENT_IDS": "local-human,local-account-machine,local-user-machine",
               "CRM_USER_MANAGEMENT_BASE_URL": "http://127.0.0.1:8080",
               "CRM_LEGAL_ENTITY_ID": "SG-LOCAL",
               "CRM_CRYPTO_KEY_ID": "local-only",
               "CRM_CRYPTO_SECRET_KEY": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
               "SERVER_PORT": "8081"},
    "account": {"DATABASE_URL": "jdbc:postgresql://127.0.0.1:5542/account_management",
                "DATABASE_USERNAME": "local_account", "DATABASE_PASSWORD": "local-only",
                "COGNITO_ISSUER": ISSUER, "COGNITO_CLIENT_ID": "local-human",
                "COGNITO_TOKEN_URI": ISSUER + "/oauth2/token",
                "USER_MANAGEMENT_CLIENT_ID": "local-account-machine",
                "USER_MANAGEMENT_CLIENT_SECRET": "local-account-secret",
                "CLIENT_MANAGEMENT_CLIENT_ID": "local-account-machine",
                "CLIENT_MANAGEMENT_CLIENT_SECRET": "local-account-secret",
                "CLIENT_MANAGEMENT_CALLER_CLIENT_ID": "local-client-machine",
                "CRM_LEGAL_ENTITY_ID": "SG-LOCAL",
                "USER_SERVICE_URL": "http://127.0.0.1:8080",
                "CLIENT_SERVICE_URL": "http://127.0.0.1:8081"},
}


def _base_env(java_home):
    env = os.environ.copy()
    env.update({"JAVA_HOME": java_home, "PATH": str(Path(java_home) / "bin") + os.pathsep + env["PATH"],
                "AWS_ACCESS_KEY_ID": "local", "AWS_SECRET_ACCESS_KEY": "local", "AWS_REGION": "us-east-1",
                "DEBUG": "false"})
    return env


def _start(name, command, cwd, env):
    log = (STATE / f"{name}.log").open("ab")
    process = subprocess.Popen(command, cwd=cwd, env=env, stdout=log, stderr=subprocess.STDOUT,
                               start_new_session=True)
    return process.pid


def _start_jar(name, java_home):
    folder = ROOT / APPS[name][0]
    jars = [path for path in (folder / "target").glob("*.jar") if not path.name.startswith("original-")]
    if len(jars) != 1:
        raise SystemExit(f"Expected one runnable jar for {name}, found {len(jars)}")
    profiles = "local,local-test" if name == "client" else "local-test"
    env = _base_env(java_home)
    env.update(SERVICE_ENV[name])
    return _start(name, [str(Path(java_home) / "bin/java"), f"-Dspring.profiles.active={profiles}",
                         "-Dcrm.local-test=true", "-jar", str(jars[0])], folder, env)


def _service_call(name, method, path, token, timeout=10):
    request = urllib.request.Request(f"http://127.0.0.1:{SERVICES[name]}{path}", method=method,
                                     headers={"Authorization": "Bearer " + token, "X-CRM-User-Initiated": "true"})
    try:
        response = urllib.request.urlopen(request, timeout=timeout)
    except urllib.error.HTTPError as exc:
        response = exc
    except Exception:
        return 503, {"error": f"{name} service unavailable"}
    raw = response.read()
    try:
        return response.status, json.loads(raw) if raw else None
    except json.JSONDecodeError:
        return response.status, {"body": raw.decode(errors="replace")}


def _warm(key, names=tuple(SERVICES), seconds=30):
    """Exercise each service's first cross-service call so its strict dependency timeouts
    are not spent on JVM, token and key-set warm-up during someone's first request."""
    agent = _jwt(key, "local-human", PEOPLE["agent"], "client-management/clients.read accounts.read", True)
    probes = {"user": "/api/v1/me", "client": "/api/v1/clients?size=1",
              "account": f"/api/v1/clients/{uuid.uuid4()}/accounts"}
    deadline = time.monotonic() + seconds
    for name in names:
        while time.monotonic() < deadline and _service_call(name, "GET", probes[name], agent)[0] >= 500:
            time.sleep(0.5)


def _pids():
    path = STATE / "pids.json"
    return json.loads(path.read_text()) if path.exists() else {}


def _stop_service(name):
    pids = _pids()
    pid = pids.pop(name, None)
    if pid is None:
        return "stopped"
    try:
        os.killpg(pid, signal.SIGTERM)
    except (ProcessLookupError, PermissionError):
        pass
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline and _healthy(name):
        time.sleep(0.5)
    (STATE / "pids.json").write_text(json.dumps(pids))
    return "stopped"


def _start_service(name):
    pids = _pids()
    if name in pids and _healthy(name):
        return "running"
    pids[name] = _start_jar(name, _java_home())
    (STATE / "pids.json").write_text(json.dumps(pids))

    def warm_when_ready():
        deadline = time.monotonic() + 120
        while time.monotonic() < deadline and not _healthy(name):
            time.sleep(1)
        _warm(LabHandler.key, (name,))

    threading.Thread(target=warm_when_ready, daemon=True).start()
    return "starting"


def _healthy(name):
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{SERVICES[name]}/actuator/health", timeout=1) as response:
            return response.status == 200
    except Exception:
        return False


def up():
    _crypto()
    import yaml  # noqa: F401: checked before the launcher starts services
    java_home = _java_home()
    docker = subprocess.run(["docker", "info"], capture_output=True, text=True)
    if docker.returncode != 0:
        raise SystemExit("Docker daemon is unavailable. Start Docker Desktop, then rerun this command.")
    STATE.mkdir(exist_ok=True)
    if (STATE / "pids.json").exists():
        raise SystemExit("The local lab may already be running. Use 'status' or 'reset' first.")
    _run(["docker", "compose", "-f", str(COMPOSE), "up", "-d", "--wait"])
    _wait("http://127.0.0.1:4566/_localstack/health", "dynamodb")
    _table()
    env = _base_env(java_home)
    for name, (folder, command) in APPS.items():
        _run(command + ["-q", "-DskipTests", "package"], cwd=ROOT / folder, env=env)
    pids = {}
    try:
        pids["lab"] = _start("lab", [sys.executable, str(Path(__file__).resolve()), "serve"], ROOT, env)
        _wait(ISSUER + "/.well-known/jwks.json", "lab")
        for name in APPS:
            pids[name] = _start_jar(name, java_home)
            _wait(f"http://127.0.0.1:{SERVICES[name]}/actuator/health", name)
        (STATE / "pids.json").write_text(json.dumps(pids))
    except BaseException:
        for pid in pids.values():
            try:
                os.killpg(pid, signal.SIGTERM)
            except (ProcessLookupError, PermissionError):
                pass
        raise
    _warm(_key())
    print("CRM lab ready: http://localhost:9090")


def status():
    try:
        with urllib.request.urlopen(ISSUER + "/lab/status", timeout=2) as response:
            print(json.dumps(json.load(response), indent=2))
    except Exception:
        print("Local CRM lab is not running")


def reset():
    pid_file = STATE / "pids.json"
    if pid_file.exists():
        for pid in json.loads(pid_file.read_text()).values():
            try:
                os.killpg(pid, signal.SIGTERM)
            except (ProcessLookupError, PermissionError):
                pass
        pid_file.unlink()
    _run(["docker", "compose", "-f", str(COMPOSE), "down", "-v"])
    for path in STATE.glob("*.log"):
        path.unlink()
    key = STATE / "issuer.pem"
    if key.exists():
        key.unlink()
    print("Local CRM data and processes reset")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("up", "serve", "status", "reset"))
    command = parser.parse_args().command
    if command == "serve":
        LabHandler.key = _key()
        ThreadingHTTPServer(("127.0.0.1", 9090), LabHandler).serve_forever()
    else:
        globals()[command]()

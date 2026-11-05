"""UC-01 deployed acceptance check. Uses one existing agent; leaves them disabled."""

import argparse
import base64
from datetime import datetime, timezone
from getpass import getpass
import json
from pathlib import Path
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
from uuid import UUID, uuid4


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def request(base, path, token, method="GET"):
    headers = {"Authorization": f"Bearer {token}", "Accept": "application/json",
               "Cache-Control": "no-cache", "X-Correlation-ID": str(uuid4())}
    if method == "POST":
        headers["Idempotency-Key"] = str(uuid4())
    req = Request(base + path, headers=headers, method=method)
    try:
        response = build_opener(NoRedirect()).open(req, timeout=5)
    except HTTPError as error:
        response = error
    with response:
        try:
            body = json.loads(response.read())
        except (ValueError, UnicodeError):
            body = None
        return response.code, body


def expiry(token):
    # Only an expiry sanity check; the deployed API validates signatures and claims.
    try:
        payload = token.split(".")[1]
        claims = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))
        if claims.get("token_use") != "access":
            raise ValueError()
        return float(claims["exp"])
    except (ValueError, IndexError, KeyError, TypeError):
        raise ValueError("Provide a Cognito access token, not an ID token.") from None


def run(base, admin, agent, paths):
    expires = expiry(agent)
    if min(expires, expiry(admin)) - time.time() < 120:
        raise ValueError("Sign in again: both access tokens need at least 120 seconds remaining.")
    status, profile = request(base, "/api/v1/me", agent)
    if status != 200 or not isinstance(profile, dict):
        raise ValueError("Agent profile preflight failed; no disable was sent.")
    if profile.get("role") != "AGENT" or profile.get("status") != "ACTIVE":
        raise ValueError("The target must be an existing ACTIVE test AGENT.")
    user_id = str(UUID(profile["id"]))
    status, actor = request(base, "/api/v1/me", admin)
    if status != 200 or not isinstance(actor, dict) or actor.get("role") not in {"ADMIN", "ROOT_ADMIN"}:
        raise ValueError("Admin profile preflight failed; no disable was sent.")
    for path in paths:
        status, _ = request(base, path, agent)
        if status != 200:
            raise ValueError(f"Preflight {path}: expected 200, got {status}; no disable was sent.")

    print("Preflight passed. Disabling the test agent; re-enable them from Team after this test.")
    started_at = datetime.now(timezone.utc).isoformat()
    started = time.monotonic()
    status, _ = request(base, f"/api/v1/users/{user_id}/disable", admin, "POST")
    disable_ms = (time.monotonic() - started) * 1000
    if status != 202:
        raise ValueError(f"Disable returned {status}; inspect the account in Team before retrying.")

    results = []
    pending = list(paths)
    while pending and time.monotonic() - started < 10:
        for path in pending[:]:
            status, body = request(base, path, agent)
            elapsed = (time.monotonic() - started) * 1000
            unexpired = time.time() < expires
            # Require an API JSON response, so an HTML edge/WAF denial cannot pass.
            denied = status in {401, 403} and isinstance(body, dict)
            if denied or status != 200:
                results.append({"path": path, "status": status,
                                "observed_ms": round(elapsed, 2),
                                "token_unexpired": unexpired,
                                "pass": denied and unexpired and elapsed <= 5000})
                pending.remove(path)
        if pending:
            time.sleep(0.25)
    for path in pending:
        results.append({"path": path, "pass": False, "reason": "No refusal observed within observation window"})
    return {"use_case": "UC-01", "started_at_utc": started_at, "base_url": base,
            "timing": "Client monotonic time from before disable request to completed denial response",
            "target_ms": 5000, "disable_status": 202, "disable_response_ms": round(disable_ms, 2),
            "sessions_tested": 1, "results": results,
            "pass": all(result["pass"] for result in results),
            "cleanup": "Agent remains disabled. Re-enable in Team; sign in afresh. Old sessions stay ended."}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True, help="Deployed website origin, e.g. https://example.cloudfront.net")
    parser.add_argument("--probe", action="append", default=[], help="Additional protected GET /api/v1/... path; must return 200 before disable")
    parser.add_argument("--output", type=Path, help="Optional sanitized JSON evidence file")
    args = parser.parse_args()
    base = args.base_url.rstrip("/")
    url = urlsplit(base)
    if url.scheme != "https" or not url.hostname or url.path or url.query or url.fragment or url.username or url.password:
        parser.error("--base-url must be an HTTPS origin with no path, credentials, query or fragment")
    paths = list(dict.fromkeys(["/api/v1/me", *args.probe]))
    if any(not p.startswith("/api/v1/") or urlsplit(p).fragment for p in paths):
        parser.error("Each --probe must be a protected /api/v1/... path")
    if args.output:
        # Check writability before changing the account; never overwrite existing evidence.
        with args.output.open("x", encoding="utf-8"):
            pass
    try:
        admin = getpass("Admin access token (hidden): ").strip()
        agent = getpass("Test agent access token (hidden): ").strip()
        report = run(base, admin, agent, paths)
        evidence = json.dumps(report, indent=2)
        if args.output:
            args.output.write_text(evidence + "\n", encoding="utf-8")
        print(evidence)
        return 0 if report["pass"] else 1
    except (ValueError, KeyError, URLError, OSError):
        # Do not print exception text: third-party errors may contain sensitive request data.
        print("ERROR: Test could not complete. Check token validity, API reachability and account state in Team.")
        print("If disable was attempted, the agent may remain disabled. No timing PASS was recorded.")
        return 2


if __name__ == "__main__":
    raise SystemExit(main())

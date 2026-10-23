"""Synthetic core-banking source for local integration tests and the dev environment.

By default it serves fixed fixture pages on loopback only. Set DEMO_CORE_BANKING_MODE=live to serve
a continuing feed for the seeded demo clients (see live.py); only then may DEMO_CORE_BANKING_HOST
bind a non-loopback address. This is not a production OAuth server or identity provider.
"""

import base64
import binascii
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import secrets
import time
from urllib.parse import parse_qs, urlsplit

from live import InvalidCursor, LiveFeed, RosterUnavailable, roster_from_environment


PAGES = json.loads(Path(__file__).with_name("pages.json").read_text(encoding="utf-8"))
SCOPE = "core-banking/transactions.read"


class Simulator(ThreadingHTTPServer):
    def __init__(self, address, client_id, client_secret, feed=None):
        super().__init__(address, Handler)
        self.client_id = client_id
        self.client_secret = client_secret
        self.feed = feed
        self.tokens = {}


class Handler(BaseHTTPRequestHandler):
    server: Simulator

    def log_message(self, format_string, *args):
        # The default handler logs paths and headers; keep demo credentials out of logs.
        pass

    def respond(self, status, payload):
        body = json.dumps(payload, separators=(",", ":")).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        if urlsplit(self.path).path != "/oauth/token":
            return self.respond(404, {"error": "not_found"})
        authorization = self.headers.get("Authorization", "")
        if not authorization.startswith("Basic "):
            return self.respond(401, {"error": "invalid_client"})
        try:
            credentials = base64.b64decode(authorization[6:], validate=True).decode("utf-8")
            client_id, client_secret = credentials.split(":", 1)
        except (ValueError, UnicodeDecodeError, binascii.Error):
            return self.respond(401, {"error": "invalid_client"})
        if not (secrets.compare_digest(client_id, self.server.client_id)
                and secrets.compare_digest(client_secret, self.server.client_secret)):
            return self.respond(401, {"error": "invalid_client"})
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            return self.respond(400, {"error": "invalid_request"})
        if length < 1 or length > 4096:
            return self.respond(400, {"error": "invalid_request"})
        try:
            form = parse_qs(self.rfile.read(length).decode("utf-8"))
        except UnicodeDecodeError:
            return self.respond(400, {"error": "invalid_request"})
        if form.get("grant_type") != ["client_credentials"] or form.get("scope") != [SCOPE]:
            return self.respond(400, {"error": "invalid_scope"})
        token = secrets.token_urlsafe(32)
        now = time.monotonic()
        self.server.tokens = {value: expiry for value, expiry in self.server.tokens.items() if expiry > now}
        self.server.tokens[token] = now + 3600
        return self.respond(200, {"access_token": token, "token_type": "Bearer", "expires_in": 3600, "scope": SCOPE})

    def do_GET(self):
        parsed = urlsplit(self.path)
        if parsed.path == "/health":
            return self.respond(200, {"status": "ok"})
        if parsed.path != "/transactions/changes":
            return self.respond(404, {"error": "not_found"})
        authorization = self.headers.get("Authorization", "")
        token = authorization[7:] if authorization.startswith("Bearer ") else ""
        if not token or self.server.tokens.get(token, 0) <= time.monotonic():
            return self.respond(401, {"error": "invalid_token"})
        query = parse_qs(parsed.query)
        if set(query) - {"limit", "cursor"} or len(query.get("limit", [])) != 1:
            return self.respond(400, {"error": "invalid_request"})
        try:
            limit = int(query["limit"][0])
        except ValueError:
            return self.respond(400, {"error": "invalid_request"})
        if limit < 1 or limit > 500:
            return self.respond(400, {"error": "invalid_request"})
        cursor = query.get("cursor", [])
        if len(cursor) > 1:
            return self.respond(400, {"error": "invalid_cursor"})
        if self.server.feed is not None:
            try:
                return self.respond(200, self.server.feed.page(cursor[0] if cursor else None, limit))
            except InvalidCursor:
                return self.respond(400, {"error": "invalid_cursor"})
            except RosterUnavailable:
                return self.respond(503, {"error": "roster_unavailable"})
        if cursor:
            value = cursor[0]
            if not value.startswith("demo-page-") or not value[10:].isdigit():
                return self.respond(400, {"error": "invalid_cursor"})
            index = int(value[10:])
        else:
            index = 0
        if index < 0 or index >= len(PAGES):
            return self.respond(400, {"error": "invalid_cursor"})
        page = PAGES[index]
        next_index = index + 1
        return self.respond(200, {
            "items": page["items"],
            "nextCursor": f"demo-page-{next_index}" if next_index < len(PAGES) else None,
            "hasMore": next_index < len(PAGES),
        })


def main():
    client_id = os.environ.get("DEMO_CORE_BANKING_CLIENT_ID")
    client_secret = os.environ.get("DEMO_CORE_BANKING_CLIENT_SECRET")
    if not client_id or not client_secret:
        raise SystemExit("Set DEMO_CORE_BANKING_CLIENT_ID and DEMO_CORE_BANKING_CLIENT_SECRET")
    port = int(os.environ.get("DEMO_CORE_BANKING_PORT", "8089"))
    live = os.environ.get("DEMO_CORE_BANKING_MODE", "fixture") == "live"
    host = os.environ.get("DEMO_CORE_BANKING_HOST", "127.0.0.1")
    if host != "127.0.0.1" and not live:
        raise SystemExit("DEMO_CORE_BANKING_HOST other than 127.0.0.1 requires DEMO_CORE_BANKING_MODE=live")
    feed = None
    if live:
        feed = LiveFeed(roster_from_environment(), tick_seconds=int(os.environ.get("DEMO_TICK_SECONDS", "30")))
    server = Simulator((host, port), client_id, client_secret, feed)
    print(f"Synthetic core-banking source listening on http://{host}:{server.server_port}", flush=True)
    print(f"Mode: {'live' if live else 'fixture'}", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()

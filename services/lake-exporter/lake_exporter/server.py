"""The lake agent over HTTP, for the CRM's "Ask the lake" page. Admins and Root Admins only.

  POST /api/v1/lake/ask        {question, history?: [{question, answer}]} -> the answer, its SQL, follow-ups;
                               202 {jobId} if it takes longer than LAKE_ASK_WAIT seconds (default 20)
  GET  /api/v1/lake/ask/{job}  the answer once ready, 202 until then
  GET  /api/v1/lake/suggest?q= questions to complete what is being typed
  GET  /api/v1/lake/popular    the most asked questions
  POST /api/v1/lake/feedback   {id, helpful, note?}; unhelpful drops the cached answer
  POST /api/v1/lake/tests      {id}; keeps the question and its SQL as an eval case
  GET  /api/v1/lake/health

Caching is shared by every Admin: the lake holds no personal data and an answer does not depend on who
asks. Entries are keyed by the data version (the last export), so a new export retires them. Questions
asked with conversation history are not cached, because their meaning depends on what came before.

Plain standard-library HTTP keeps the image small; each request gets its own DuckDB connection over
shared in-memory tables, which are reloaded when a new export lands.
"""
import hashlib
import json
import os
import re
import secrets
import threading
import time
from collections import OrderedDict
from concurrent.futures import ThreadPoolExecutor, TimeoutError as FutureTimeout
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

from . import agent, golden, lake

PREFIX = "/api/v1/lake"
MAX_BODY = 32 * 1024
ADMIN_ROLES = {"ADMIN", "ROOT_ADMIN"}
STARTERS = [
    "How many cases are open in each category right now?",
    "Which clients were charged the same amount twice within 10 minutes?",
    "What is the median number of days to close a dispute?",
    "Which agents have the most open cases?",
    "How has the failed-withdrawal rate changed month by month?",
] + [g.question for g in golden.QUESTIONS]


class Lru(OrderedDict):
    def __init__(self, size):
        super().__init__()
        self.size = size
        self.lock = threading.Lock()

    def get_item(self, key):
        with self.lock:
            if key not in self:
                return None
            self.move_to_end(key)
            return self[key]

    def put(self, key, value):
        with self.lock:
            self[key] = value
            self.move_to_end(key)
            while len(self) > self.size:
                self.popitem(last=False)

    def drop(self, key):
        with self.lock:
            self.pop(key, None)


def normalise(question):
    return " ".join(re.sub(r"[^\w\s%$.-]", " ", question.lower()).split())


def tidiest(current, new):
    """The wording to show for a question: one written as a question, starting with a capital, wins."""
    def score(text):
        return (text.endswith("?"), text[:1].isupper(), -len(text))
    return new if current is None or score(new) > score(current) else current


class Store:
    """What should outlive a restart: question counts, feedback and saved tests, as JSON lines in a folder.

    Local runs keep it under the lake folder; on AWS point LAKE_STATE_DIR at an attached volume, or leave it
    in the task's own disk, where counts restart with the task (see the README)."""

    def __init__(self, folder):
        self.folder = Path(folder)
        self.folder.mkdir(parents=True, exist_ok=True)
        self.lock = threading.Lock()

    def append(self, name, record):
        with self.lock, open(self.folder / f"{name}.jsonl", "a") as out:
            out.write(json.dumps(record, default=str) + "\n")

    def read(self, name):
        path = self.folder / f"{name}.jsonl"
        return [json.loads(line) for line in path.read_text().splitlines() if line.strip()] if path.exists() else []


class Lake:
    """The lake's tables in memory, reloaded when a newer export appears (checked at most once a minute)."""

    def __init__(self, env):
        self.env = env
        self.lock = threading.Lock()
        self.tables, self.version, self.marker, self.checked = {}, "", None, 0.0
        self.profile = ""  # what the agent is told the data looks like, rebuilt with each export
        self.catalog = None
        try:
            self.refresh(force=True)
        except Exception as error:
            # Start anyway, so a missing route or permission shows on /health instead of as a crash loop;
            # the next request tries again.
            print(f"lake load failed {type(error).__name__}", flush=True)
            self.checked = 0.0

    def refresh(self, force=False):
        if not force and time.monotonic() - self.checked < 60:
            return
        with self.lock:
            self.checked = time.monotonic()
            try:
                catalog = self.catalog = self.catalog or lake.open_catalog(self.env)
                marker = lake.export_marker(catalog)
                if force or marker != self.marker:
                    tables = lake.load_tables(catalog)
                    self.tables, self.marker = tables, marker
                    loaded = agent.engine_from(tables)
                    self.version, self.profile = agent.freshness(loaded), agent.data_profile(loaded)
            except Exception as error:
                self.catalog = None  # open it afresh next time
                if force:
                    raise
                # The catalog could not be reached: keep answering from the data already loaded.
                print(f"lake check failed {type(error).__name__}", flush=True)

    def engine(self):
        self.refresh()
        return agent.engine_from(self.tables)


class App:
    def __init__(self, env, converse=None):
        self.env = env
        self.model = env.get("LAKE_AGENT_MODEL", agent.MODEL)
        self.converse = converse or agent.bedrock(env.get("AWS_REGION", "ap-southeast-1"))
        self.lake = Lake(env)
        self.store = Store(env.get("LAKE_STATE_DIR") or Path(env.get("LAKE_DIR", "lake-data")) / "agent-state")
        self.answers = Lru(500)  # question + data version -> answer, shared by every Admin
        self.by_id = Lru(2000)  # answer id -> answer, for feedback and saving tests
        self.sql = Lru(2000)  # data version + SQL -> rows
        self.counts, self.wording = {}, {}  # normalised question -> times asked, and how it was last written
        for record in self.store.read("asked"):
            key = normalise(record["question"])
            self.counts[key] = self.counts.get(key, 0) + 1
            self.wording[key] = tidiest(self.wording.get(key), record["question"])
        self.auth = Auth(env)
        # Answers can take a minute; CloudFront gives an origin 30 seconds. Long ones finish in the
        # background and the page fetches them by job id.
        self.jobs = Lru(500)
        self.pool = ThreadPoolExecutor(max_workers=int(env.get("LAKE_AGENT_WORKERS", "4")))
        self.wait = float(env.get("LAKE_ASK_WAIT", "20"))

    def start(self, question, history, wait=None):
        """Answer within the wait if possible; otherwise a job id to fetch it with later, and its steps so far.
        `wait` (seconds, up to LAKE_ASK_WAIT) lets the page come back quickly to show progress."""
        job = secrets.token_urlsafe(12)
        steps = []
        future = self.pool.submit(self.ask, question, history, steps.append)
        self.jobs.put(job, (future, steps))
        timeout = self.wait if wait is None else max(0.0, min(float(wait), self.wait))
        try:
            return 200, future.result(timeout=timeout)
        except FutureTimeout:
            return 202, {"jobId": job, "status": "running", "steps": list(steps)}

    def job(self, job):
        found = self.jobs.get_item(job)
        if found is None:
            raise NotFound("That question has expired; ask again.")
        future, steps = found
        if not future.done():
            return 202, {"jobId": job, "status": "running", "steps": list(steps)}
        return 200, future.result()

    def sql_cache(self, version):
        app = self

        class View:
            def __contains__(self, key):
                return app.sql.get_item((version, key)) is not None

            def __getitem__(self, key):
                return app.sql.get_item((version, key))

            def __setitem__(self, key, value):
                app.sql.put((version, key), value)

        return View()

    def ask(self, question, history, on_step=None):
        question = question.strip()
        if not question:
            raise BadRequest("Ask a question.")
        duck = self.lake.engine()
        version = self.lake.version
        if not self.lake.tables:
            raise Unavailable("The lake has no data yet: the first export runs within 15 minutes of starting.")
        key = (normalise(question), version, self.model)
        cached = None if history else self.answers.get_item(key)
        if cached:
            result = dict(cached, cached=True)
        else:
            answer = agent.ask(question, duck, self.converse, self.model, history=history, sql_cache=self.sql_cache(version),
                               profile=self.lake.profile or None, on_step=on_step)
            result = {
                "id": secrets.token_urlsafe(12), "question": question, "answer": answer.text,
                "queries": [{"sql": sql.strip(), "columns": columns, "rows": [[agent._plain(v) for v in row] for row in rows or []],
                             "error": error} for sql, columns, rows, error in answer.queries],
                "followUps": answer.follow_ups or self.suggest(question, limit=3, exclude=question),
                "flags": answer.flags, "unchecked": answer.unchecked, "steps": answer.steps,
                "dataAsOf": version, "model": self.model, "cached": False,
            }
            refused = any(q["error"] for q in result["queries"]) and not any(not q["error"] for q in result["queries"])
            if not history and not answer.flags and not answer.unchecked and not refused and answer.queries:
                self.answers.put(key, result)
        self.by_id.put(result["id"], dict(result, key=key))
        self.counts[normalise(question)] = self.counts.get(normalise(question), 0) + 1
        self.wording[normalise(question)] = tidiest(self.wording.get(normalise(question)), question)
        self.store.append("asked", {"question": question, "at": datetime.now(timezone.utc)})
        return result

    def suggest(self, prefix, limit=6, exclude=None):
        """Questions to offer as someone types: earlier questions and starters, the more asked the higher."""
        typed = normalise(prefix)
        words = set(typed.split())
        candidates = {normalise(q): q for q in STARTERS}
        candidates.update(self.wording)
        candidates.update({normalise(t["question"]): t["question"] for t in self.store.read("tests")})
        scored = []
        for key, text in candidates.items():
            if exclude and key == normalise(exclude):
                continue
            overlap = len(words & set(key.split()))
            starts = typed and key.startswith(typed)
            if typed and not starts and overlap == 0:
                continue
            scored.append((starts, overlap, self.counts.get(key, 0), -len(key), text[:1].upper() + text[1:]))
        scored.sort(reverse=True)
        return [item[-1] for item in scored[:limit]]

    def popular(self, limit=8):
        ranked = sorted(self.counts.items(), key=lambda item: -item[1])[:limit]
        return [{"question": self.wording.get(q, q), "count": n} for q, n in ranked]

    def feedback(self, answer_id, helpful, note, who):
        saved = self.by_id.get_item(answer_id)
        if saved is None:
            raise NotFound("That answer has expired; ask again.")
        if not helpful:
            self.answers.drop(saved["key"])  # nobody else gets an answer someone found wrong
        self.store.append("feedback", {"id": answer_id, "question": saved["question"], "helpful": bool(helpful),
                                       "note": (note or "")[:1000], "by": who, "at": datetime.now(timezone.utc),
                                       "answer": saved["answer"][:4000], "sql": [q["sql"] for q in saved["queries"]]})

    def save_test(self, answer_id, who):
        saved = self.by_id.get_item(answer_id)
        if saved is None:
            raise NotFound("That answer has expired; ask again.")
        good = [q for q in saved["queries"] if not q["error"]]
        if not good:
            raise BadRequest("This answer ran no query, so there is nothing to test against.")
        self.store.append("tests", {"question": saved["question"], "sql": good[-1]["sql"], "by": who,
                                    "at": datetime.now(timezone.utc), "dataAsOf": saved["dataAsOf"]})


class BadRequest(Exception):
    status = 400


class NotFound(Exception):
    status = 404


class Forbidden(Exception):
    status = 403


class Auth:
    """Who is asking. Locally (LAKE_AGENT_AUTH=local) the X-Staff-Role header is trusted, as the other
    services' local profiles trust theirs. Otherwise the Cognito access token is verified and the caller's
    role and status are read live from User Management, as the case service does."""

    def __init__(self, env):
        self.local = env.get("LAKE_AGENT_AUTH") == "local"
        self.users = env.get("USER_MANAGEMENT_URL", "http://localhost:8081").rstrip("/")
        self.issuer = env.get("COGNITO_ISSUER_URI", "")
        self.client_ids = {c for c in env.get("COGNITO_CLIENT_IDS", "").split(",") if c}
        self.roles = Lru(1000)
        self.jwks = None

    def staff(self, headers):
        if self.local:
            role = headers.get("X-Staff-Role", "ADMIN").upper()
            if role not in ADMIN_ROLES:
                raise Forbidden("Only Admins and Root Admins can ask the lake.")
            return "local-" + role.lower()
        authorization = headers.get("Authorization", "")
        if not authorization.startswith("Bearer "):
            raise Unauthorised("Sign in again.")
        token = authorization[7:]
        claims = self.verify(token)
        digest = hashlib.sha256(token.encode()).hexdigest()
        cached = self.roles.get_item(digest)
        if cached is None or cached[1] < time.monotonic():
            cached = (self.role(authorization), time.monotonic() + 60)
            self.roles.put(digest, cached)
        if cached[0] not in ADMIN_ROLES:
            raise Forbidden("Only Admins and Root Admins can ask the lake.")
        return claims.get("sub", "unknown")

    def verify(self, token):
        import jwt

        if self.jwks is None:
            self.jwks = jwt.PyJWKClient(f"{self.issuer}/.well-known/jwks.json", cache_keys=True)
        try:
            key = self.jwks.get_signing_key_from_jwt(token).key
            claims = jwt.decode(token, key, algorithms=["RS256"], issuer=self.issuer, options={"verify_aud": False})
        except jwt.PyJWKClientConnectionError as error:
            raise Unavailable("Sign-in could not be checked. Try again shortly.") from error
        except jwt.PyJWTError as error:
            raise Unauthorised("Sign in again.") from error
        if claims.get("token_use") != "access" or (self.client_ids and claims.get("client_id") not in self.client_ids):
            raise Unauthorised("Sign in again.")
        return claims

    def role(self, authorization):
        from urllib.error import HTTPError, URLError
        from urllib.request import Request, urlopen

        request = Request(f"{self.users}/api/v1/me", headers={"Authorization": authorization})
        try:
            with urlopen(request, timeout=5) as response:
                profile = json.loads(response.read())
        except HTTPError as error:  # User Management's answer stands: signed out, or not allowed in
            if error.code == 401:
                raise Unauthorised("Sign in again.") from error
            if error.code == 403:
                raise Forbidden("Only Admins and Root Admins can ask the lake.") from error
            raise Unavailable("Your role could not be checked. Try again shortly.") from error
        except (URLError, TimeoutError) as error:
            raise Unavailable("Your role could not be checked. Try again shortly.") from error
        return profile.get("role") if profile.get("status") == "ACTIVE" else None


class Unauthorised(Exception):
    status = 401


class Unavailable(Exception):
    status = 503


def handler(app):
    class Handler(BaseHTTPRequestHandler):
        server_version = "lake-agent"

        def log_message(self, fmt, *args):  # questions are not logged: they are Admins' working notes
            print(f"{self.command} {urlparse(self.path).path} {args[1] if len(args) > 1 else ''}", flush=True)

        def send(self, status, body=None):
            data = b"" if body is None else json.dumps(body, default=str).encode()
            self.send_response(status)
            if body is not None:
                self.send_header("Content-Type", "application/problem+json" if status >= 400 else "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(data)

        def body(self):
            length = int(self.headers.get("Content-Length") or 0)
            if length > MAX_BODY:
                raise BadRequest("Request too large.")
            try:
                return json.loads(self.rfile.read(length) or b"{}")
            except json.JSONDecodeError as error:
                raise BadRequest("Send JSON.") from error

        def route(self, method):
            url = urlparse(self.path)
            if url.path == f"{PREFIX}/health":
                # The load balancer asks every 30 seconds, so a new export is loaded before anyone asks about it.
                app.lake.refresh()
                return self.send(200, {"status": "ok" if app.lake.tables else "no data yet", "dataAsOf": app.lake.version})
            if not url.path.startswith(PREFIX):
                raise NotFound("Not found.")
            who = app.auth.staff(self.headers)
            path = url.path[len(PREFIX):]
            if method == "POST" and path == "/ask":
                body = self.body()
                history = [(h.get("question", ""), h.get("answer", "")) for h in body.get("history", [])[-3:] if isinstance(h, dict)]
                wait = body.get("wait")
                return self.send(*app.start(str(body.get("question", "")), history,
                                            wait if isinstance(wait, (int, float)) and not isinstance(wait, bool) else None))
            if method == "GET" and path.startswith("/ask/"):
                return self.send(*app.job(path[len("/ask/"):]))
            if method == "GET" and path == "/suggest":
                return self.send(200, {"suggestions": app.suggest(parse_qs(url.query).get("q", [""])[0][:200])})
            if method == "GET" and path == "/popular":
                return self.send(200, {"questions": app.popular()})
            if method == "POST" and path == "/feedback":
                body = self.body()
                app.feedback(str(body.get("id", "")), bool(body.get("helpful")), body.get("note"), who)
                return self.send(204)
            if method == "POST" and path == "/tests":
                app.save_test(str(self.body().get("id", "")), who)
                return self.send(201, {"saved": True})
            raise NotFound("Not found.")

        def handle_method(self, method):
            try:
                self.route(method)
            except (BadRequest, NotFound, Forbidden, Unauthorised, Unavailable) as error:
                self.send(error.status, {"type": "about:blank", "title": str(error), "status": error.status})
            except Exception as error:  # never show internals; the type is enough to find it in the log
                print(f"error {type(error).__name__}", flush=True)
                status = 502 if "botocore" in type(error).__module__ else 500
                self.send(status, {"type": "about:blank", "title": "The lake agent could not answer. Try again shortly.", "status": status})

        def do_GET(self):
            self.handle_method("GET")

        def do_POST(self):
            self.handle_method("POST")

    return Handler


def serve(env, converse=None):
    app = App(env, converse)
    port = int(env.get("PORT", "8090"))
    server = ThreadingHTTPServer(("0.0.0.0", port), handler(app))
    print(f"Lake agent on :{port}, data as of {app.lake.version}", flush=True)
    server.serve_forever()

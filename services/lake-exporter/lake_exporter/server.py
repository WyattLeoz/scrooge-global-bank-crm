"""The lake agent over HTTP, for the CRM's "Ask the lake" page. Admins and Root Admins only.

  POST /api/v1/lake/ask        {question, history?: [answer id]} -> the answer, its SQL, follow-ups;
                               202 {jobId} if it takes longer than LAKE_ASK_WAIT seconds (default 20)
  GET  /api/v1/lake/ask/{job}  the answer once ready, 202 until then
  GET  /api/v1/lake/suggest?q= questions to complete what is being typed
  GET  /api/v1/lake/popular    the most asked questions
  POST /api/v1/lake/feedback   {id, helpful, note?}; unhelpful drops the cached answer
  POST /api/v1/lake/tests      {id}; keeps the question and its SQL as an eval case
  GET  /api/v1/lake/reviews    answers given in the last 30 days, with their checks and the nightly judge's
                               verdict when sampled: an Admin's own; a Root Admin's everyone's (?by= one Admin),
                               with the nightly runs
  GET  /api/v1/lake/reviews/{id}  one of those answers in full: its SQL, the judge's reasons, the feedback
  POST /api/v1/lake/reviews/{id}/triage  {test?: answer|limit, sql?, overruled?: [criterion]}; Root Admins only:
                               keeps a reviewed answer as an eval case and records where the judge was wrong
  GET  /api/v1/lake/health

Caching is shared by every Admin: the lake holds no personal data and an answer does not depend on who
asks. Entries are keyed by the data version (the last export), so a new export retires them. Questions
asked with conversation history are not cached, because their meaning depends on what came before.
History is the ids of earlier answers, never their text: each is looked up among the answers this asker
was given, so nobody can put words in the agent's mouth that it then takes as its own.

Cached answers, questions being worked out, counts, feedback and saved tests are kept in state.py's store,
a DynamoDB table on AWS, so any copy of the agent can answer any request and a restart loses nothing.
Each answer is remembered with how it went (checks, time taken), and each time someone is given it, who
and when, for 30 days, so a sample can be reviewed afterwards.

Saved tests also teach: a new question is shown up to three earlier ones like it (the golden questions and
the saved tests) with SQL that still runs on this export (examples.py), and the answer records which.

Plain standard-library HTTP keeps the image small; each request gets its own DuckDB connection over
shared in-memory tables, which are reloaded when a new export lands.
"""
import hashlib
import json
import os
import secrets
import socket
import ssl
import tempfile
import threading
import time
from collections import OrderedDict
from concurrent.futures import ThreadPoolExecutor, TimeoutError as FutureTimeout
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

from . import agent, audit, examples, golden, lake, online, state
from .examples import normalise

PREFIX = "/api/v1/lake"
MAX_BODY = 32 * 1024
ADMIN_ROLES = {"ADMIN", "ROOT_ADMIN"}
STARTERS = [
    "How many cases are open in each category right now?",
    "Which clients were charged the same amount twice within 10 minutes?",
    "What is the median number of days to close a dispute?",
    "Which agents have the most open cases?",
    "How has the failed-withdrawal rate changed month by month?",
    "How many disputes closed after their deadline last month?",
    "How many repeat cases were merged into an earlier case each week?",
] + [g.question for g in golden.QUESTIONS]
ANSWER_TTL = 24 * 3600  # a cached answer; a new export retires it sooner
REMEMBERED_TTL = 30 * 24 * 3600  # what feedback, "Save as test" and the nightly judge need from an answer, and who asked
JOB_TTL = 3600
JOB_STALE = 600  # a job recorded without a deadline (by an earlier release) and no progress for this long is gone
JOB_GRACE = 30  # after its deadline, a job still running on no copy that holds it was on a copy that stopped
STOPPED = "The copy answering this stopped before it finished. Ask again."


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


def tidiest(current, new):
    """The wording to show for a question: one written as a question, starting with a capital, wins."""
    def score(text):
        return (text.endswith("?"), text[:1].isupper(), -len(text))
    return new if current is None or score(new) > score(current) else current


class Lake:
    """The lake's tables in memory, as this deployment's legal entity may see them (lake.for_entity), reloaded when a
    newer export appears (checked at most once a minute)."""

    def __init__(self, env):
        self.env = env
        # Admins see their legal entity's rows only. A deployment serves one entity, so an Admin's entity is the
        # deployment's (as User Management records it on their audit events).
        self.entity = env.get("LAKE_LEGAL_ENTITY_ID", "sg")
        self.lock = threading.Lock()
        self.tables, self.version, self.marker, self.checked = {}, "", None, float("-inf")
        self.profile = ""  # what the agent is told the data looks like, rebuilt with each export
        self.catalog = None
        try:
            self.refresh(force=True)
        except Exception as error:
            # Start anyway, so a missing route or permission shows on /health instead of as a crash loop;
            # the next request tries again.
            print(f"lake load failed {type(error).__name__}", flush=True)
            self.checked = float("-inf")

    def refresh(self, force=False):
        if not force and time.monotonic() - self.checked < 60:
            return
        with self.lock:
            self.checked = time.monotonic()
            try:
                catalog = self.catalog = self.catalog or lake.open_catalog(self.env)
                marker = lake.export_marker(catalog)
                if force or marker != self.marker:
                    tables = lake.for_entity(lake.load_tables(catalog), self.entity)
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
        self.keep_reasoning = env.get("LAKE_AGENT_KEEP_REASONING", "0") == "1"  # 1: send earlier reasoning back
        # The page gives up after 180 s (GIVE_UP_MS in frontend/src/api/lake.ts), so an answer must come back before.
        self.deadline = float(env.get("LAKE_ANSWER_SECONDS", "150"))
        self.converse = converse or agent.bedrock(env.get("AWS_REGION", "ap-southeast-1"))
        self.lake = Lake(env)
        self.state = state.open_state(env)
        self.audit = audit.Audit(env, self.state)
        self.sql = Lru(2000)  # data version + SQL -> rows, for this copy only
        self.example_runs = Lru(500)  # data version + an example's SQL -> whether it still runs
        self.listed = {}  # kind -> (when read, its records): suggestions read counts and tests at most every 30 s
        self.auth = Auth(env)
        # Answers can take a minute; CloudFront gives an origin 30 seconds. Long ones finish in the
        # background and the page fetches them by job id, from whichever copy it reaches.
        self.jobs = Lru(500)  # job id -> future, for jobs this copy is running
        self.copy = f"{socket.gethostname()}:{os.getpid()}:{secrets.token_hex(4)}"  # which copy owns a job, for the log
        self.pool = ThreadPoolExecutor(max_workers=int(env.get("LAKE_AGENT_WORKERS", "4")))
        self.wait = float(env.get("LAKE_ASK_WAIT", "20"))

    def start(self, question, history, wait=None, asker=None):
        """Answer within the wait if possible; otherwise a job id to fetch it with later, and its steps so far.
        `wait` (seconds, up to LAKE_ASK_WAIT) lets the page come back quickly to show progress."""
        job = secrets.token_urlsafe(12)
        # The copy answers within self.deadline, so a job still running well after it was on a copy that stopped.
        running = {"status": "running", "owner": self.copy, "deadline": time.time() + self.deadline + JOB_GRACE,
                   "asker": asker[0] if asker else None}
        self.state.put("job", job, {**running, "steps": [], "at": time.time()}, JOB_TTL)
        future = self.pool.submit(self.run_job, job, question, history, asker, running)
        self.jobs.put(job, future)
        timeout = self.wait if wait is None else max(0.0, min(float(wait), self.wait))
        try:
            return 200, future.result(timeout=timeout)
        except FutureTimeout:
            return self.job(job)

    def run_job(self, job, question, history, asker=None, running=None):
        """Answers and records how it went, so another copy can report it."""
        steps = []
        running = running or {"status": "running"}

        def step(item):
            steps.append(item)
            self.state.put("job", job, {**running, "steps": steps, "at": time.time()}, JOB_TTL)

        try:
            result = self.ask(question, history, step, asker)
        except Exception as error:
            known = isinstance(error, (BadRequest, NotFound, Unavailable))
            if asker:
                self.audit.record("LAKE_QUESTION_ASKED", asker[0], job, "FAILED", audit.reason(error), {"jobId": job})
            self.state.put("job", job, {"status": "failed", "error": type(error).__name__ if known else "Unavailable",
                                        "title": str(error) if known else "The lake agent could not answer. Try again shortly."}, JOB_TTL)
            raise
        try:
            self.state.put("job", job, {"status": "done", "result": result}, JOB_TTL)
        except Exception as error:  # too large to keep, say: the copy that ran it still has it
            print(f"job not kept {type(error).__name__}", flush=True)
            self.state.put("job", job, {"status": "failed", "error": "Unavailable",
                                        "title": "The answer could not be kept. Ask again."}, JOB_TTL)
        return result

    def job(self, job):
        future = self.jobs.get_item(job)
        if future is not None and future.done():
            return 200, future.result()
        found = self.state.get("job", job)
        if found is None or ("deadline" not in found and found["status"] == "running" and time.time() - found["at"] > JOB_STALE):
            raise NotFound("That question has expired; ask again.")
        if found["status"] == "running" and future is None and time.time() > found["deadline"]:
            # Past its deadline and not running here: the copy that owned it stopped (a deploy, a scale-in, a crash),
            # since a live one would have recorded an answer or a failure by now. Say so once, for every copy.
            print(f"job orphaned owner={found.get('owner', 'unknown')}", flush=True)
            if asker := found.get("asker"):
                self.audit.record("LAKE_QUESTION_ASKED", asker, job, "FAILED", "COPY_STOPPED", {"jobId": job})
            found = {"status": "failed", "error": "Unavailable", "title": STOPPED}
            self.state.put("job", job, found, JOB_TTL)
        if found["status"] == "running":
            return 202, {"jobId": job, "status": "running", "steps": found["steps"]}
        if found["status"] == "failed":
            raise {"BadRequest": BadRequest, "NotFound": NotFound}.get(found["error"], Unavailable)(found["title"])
        return 200, found["result"]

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

    def earlier(self, answer_ids, asker):
        """The (question, answer) turns behind earlier answer ids, oldest first. An id that has expired, or
        that was never given to this asker, is left out. Without an asker (tests, scripts) any remembered
        answer counts."""
        turns = []
        for answer_id in answer_ids[-3:]:
            saved = self.state.get("remembered", answer_id)
            given = self.state.get("given", f"{answer_id}#{asker[0]}") if asker else saved
            if saved and given:
                turns.append((given.get("question", saved["question"]), saved["answer"]))
        return turns

    def ask(self, question, history, on_step=None, asker=None):
        """`history` is the ids of earlier answers in this conversation. `asker` is (who, role); without one
        (tests, scripts) nobody is recorded as having asked."""
        started = time.monotonic()
        question = question.strip()
        if not question:
            raise BadRequest("Ask a question.")
        history = self.earlier(history, asker)
        duck = self.lake.engine()
        version = self.lake.version
        if not self.lake.tables:
            raise Unavailable("The lake has no data yet: the first export runs within 15 minutes of starting.")
        key = hashlib.sha256(json.dumps([normalise(question), version, self.model, self.lake.entity]).encode()).hexdigest()
        cached = None if history else self.state.get("answer", key)
        if cached:
            result = dict(cached, cached=True)
        else:
            shown = self.examples_for(question, duck, version)
            answer = agent.ask(question, duck, self.converse, self.model, history=history, sql_cache=self.sql_cache(version),
                               profile=self.lake.profile or None, on_step=on_step, examples=shown,
                               keep_reasoning=self.keep_reasoning, deadline=self.deadline)
            result = {
                "id": secrets.token_urlsafe(12), "question": question, "answer": answer.text,
                "queries": [{"sql": sql.strip(), "columns": columns, "rows": [[agent._plain(v) for v in row] for row in rows or []],
                             "error": error, **({"chart": answer.charts[i]} if i in answer.charts else {})}
                            for i, (sql, columns, rows, error) in enumerate(answer.queries)],
                "followUps": answer.follow_ups or self.suggest(question, limit=3, exclude=question),
                "flags": answer.flags, "unchecked": answer.unchecked, "rechecked": answer.rechecked, "steps": answer.steps,
                "dataAsOf": version, "model": self.model, "cached": False, "seconds": round(time.monotonic() - started, 1),
                "examples": [earlier for earlier, _ in shown], "timedOut": answer.timed_out, "totals": answer.totals,
                "answeredAt": datetime.now(timezone.utc).isoformat(),
            }
            refused = any(q["error"] for q in result["queries"]) and not any(not q["error"] for q in result["queries"])
            if not history and not answer.flags and not answer.unchecked and not refused and answer.queries and not answer.timed_out:
                try:
                    self.state.put("answer", key, result, ANSWER_TTL)
                except Exception as error:  # too large to keep, say: answered, just not cached
                    print(f"answer not cached {type(error).__name__}", flush=True)
        # A cached answer is remembered again with what was recorded when it was worked out.
        self.state.put("remembered", result["id"], {
            "key": key, "question": result["question"], "answer": result["answer"][:4000], "dataAsOf": result["dataAsOf"],
            "sql": [q["sql"] for q in result["queries"]], "goodSql": [q["sql"] for q in result["queries"] if not q["error"]],
            "flags": result["flags"], "unchecked": result["unchecked"], "rechecked": result.get("rechecked", []),
            "seconds": result.get("seconds"), "model": result["model"], "answeredAt": result.get("answeredAt"),
            "examples": result.get("examples", []), "timedOut": result.get("timedOut", False), "totals": result.get("totals"),
        }, REMEMBERED_TTL)
        # How the time went, one line per answer: numbers and labels only, never the question, SQL or answer.
        print(json.dumps({"event": "lake-answer", "model": result["model"], "cached": result["cached"],
                          "timedOut": result.get("timedOut", False), "rechecked": len(result.get("rechecked") or []),
                          "unchecked": len(result.get("unchecked") or []), "flags": len(result.get("flags") or []),
                          "examples": len(result.get("examples") or []),
                          "stepLimit": result["answer"].startswith("I could not finish within the step limit"),
                          # A cached answer made no model calls now: only how long it took to serve.
                          **({"seconds": round(time.monotonic() - started, 2)} if result["cached"] else result.get("totals") or {})}),
              flush=True)
        if asker:
            at = datetime.now(timezone.utc)
            # One record per time someone is given an answer: a cached answer can reach several Admins.
            self.state.put("asked", f"{at.isoformat()}#{result['id']}", {
                "id": result["id"], "question": question, "by": asker[0], "role": asker[1], "at": at.isoformat(),
                "cached": result["cached"]}, REMEMBERED_TTL)
            # Looked up directly when a follow-up names this answer as history.
            self.state.put("given", f"{result['id']}#{asker[0]}", {"question": question}, REMEMBERED_TTL)
            self.audit_question(asker, result, bool(history))
        counted = self.state.get("count", normalise(question))
        self.state.add("count", normalise(question), {"question": tidiest(counted and counted["question"], question)})
        self.listed.pop("count", None)
        return result

    def audit_question(self, asker, result, follow_up):
        """Who was given which answer, on which data, from which tables: never the question, answer or SQL."""
        ran = [q for q in result["queries"] if not q["error"]]
        tables = sorted({name for q in ran for name in agent.tables_in(q["sql"])})
        self.audit.record("LAKE_QUESTION_ASKED", asker[0], result["id"], reason_code="FROM_CACHE" if result["cached"] else "ANSWERED",
                          details={"answerId": result["id"], "dataVersion": result["dataAsOf"], "model": result["model"],
                                   "tables": ",".join(tables) or None, "queries": len(ran), "rows": sum(len(q["rows"]) for q in ran),
                                   "cached": bool(result["cached"]), "followUp": follow_up,
                                   "timedOut": bool(result.get("timedOut")), "unchecked": len(result.get("unchecked") or []),
                                   "flags": len(result.get("flags") or [])})

    def examples_for(self, question, duck, version):
        """Earlier questions like this one with SQL that still runs on this export (examples.similar)."""
        shown = []
        for earlier, sql in examples.similar(question, examples.pool(self.records("test").values()), limit=5):
            runs = self.example_runs.get_item((version, sql))
            if runs is None:
                try:
                    agent.run_sql(duck, sql)
                    runs = True
                except ValueError:  # a column renamed since it was saved, say
                    runs = False
                self.example_runs.put((version, sql), runs)
            if runs and len(shown) < 3:
                shown.append((earlier, sql))
        return shown

    def records(self, kind):
        """Counts or saved tests, read again when 30 seconds old or after this copy changed them."""
        when, found = self.listed.get(kind, (0.0, None))
        if found is None or time.monotonic() - when > 30:
            found = self.state.items(kind)
            self.listed[kind] = (time.monotonic(), found)
        return found

    def suggest(self, prefix, limit=6, exclude=None):
        """Questions to offer as someone types: earlier questions and starters, the more asked the higher."""
        typed = normalise(prefix)
        words = set(typed.split())
        counts = self.records("count")
        candidates = {normalise(q): q for q in STARTERS}
        candidates.update({key: record["question"] for key, record in counts.items()})
        tests = self.records("test")
        candidates.update({key: record["question"] for key, record in tests.items()})
        # A limit case is a question the agent should decline, so it is never offered to type.
        declined = {key for key, record in tests.items() if record.get("kind") == "limit"}
        scored = []
        for key, text in candidates.items():
            if (exclude and key == normalise(exclude)) or key in declined:
                continue
            overlap = len(words & set(key.split()))
            starts = typed and key.startswith(typed)
            if typed and not starts and overlap == 0:
                continue
            scored.append((starts, overlap, counts.get(key, {}).get("n", 0), -len(key), text[:1].upper() + text[1:]))
        scored.sort(reverse=True)
        return [item[-1] for item in scored[:limit]]

    def popular(self, limit=8):
        ranked = sorted(self.records("count").values(), key=lambda record: -record["n"])[:limit]
        return [{"question": record["question"], "count": record["n"]} for record in ranked]

    def feedback(self, answer_id, helpful, note, who):
        saved = self.state.get("remembered", answer_id)
        if saved is None:
            raise NotFound("That answer has expired; ask again.")
        if not helpful:
            self.state.drop("answer", saved["key"])  # nobody else gets an answer someone found wrong
        at = datetime.now(timezone.utc)
        self.state.put("feedback", f"{at.isoformat()}#{answer_id}", {
            "id": answer_id, "question": saved["question"], "helpful": bool(helpful), "note": (note or "")[:1000],
            "by": who, "at": at, "answer": saved["answer"], "sql": saved["sql"]})
        self.audit.record("LAKE_ANSWER_FEEDBACK", who, answer_id, reason_code="HELPFUL" if helpful else "UNHELPFUL",
                          details={"answerId": answer_id, "withNote": bool((note or "").strip())})

    def save_test(self, answer_id, who):
        saved = self.state.get("remembered", answer_id)
        if saved is None:
            raise NotFound("That answer has expired; ask again.")
        if not saved["goodSql"]:
            raise BadRequest("This answer ran no query, so there is nothing to test against.")
        # One test per question: saving it again keeps the newer SQL.
        self.state.put("test", normalise(saved["question"]), {"question": saved["question"], "sql": saved["goodSql"][-1], "by": who,
                                                              "at": datetime.now(timezone.utc), "dataAsOf": saved["dataAsOf"]})
        self.listed.pop("test", None)
        self.audit.record("LAKE_TEST_SAVED", who, answer_id, details={"answerId": answer_id, "dataVersion": saved["dataAsOf"]})

    def reviews(self, asker, by=None):
        """Answers given in the last 30 days, newest first, with how each went. An Admin sees the ones they
        were given; a Root Admin sees everyone's, or one Admin's with `by`, and the nightly runs."""
        who, role = asker
        root = role == "ROOT_ADMIN"
        asked = [a for a in self.state.items("asked").values() if (root and (by is None or a["by"] == by)) or a["by"] == who]
        asked.sort(key=lambda a: str(a["at"]), reverse=True)
        remembered, verdicts, triaged = self.state.items("remembered"), self.state.items("review"), self.state.items("triage")
        rated = {}
        for record in sorted(self.state.items("feedback").values(), key=lambda f: str(f["at"])):
            rated[(record["id"], record["by"])] = record["helpful"]
        answers, criteria = [], {}
        for a in asked[:MAX_REVIEWS]:
            saved = remembered.get(a["id"])
            if saved is None:
                continue
            verdict = verdicts.get(a["id"])
            answers.append({
                "askId": f"{a['at']}#{a['id']}#{a['by']}", "id": a["id"], "question": a.get("question") or saved["question"], "askedAt": a["at"],
                **({"by": a["by"], "role": a["role"]} if root else {}),
                "cached": a["cached"], "seconds": saved.get("seconds"), "grounding": grounding(saved),
                "safetyCheck": bool(saved.get("flags")), "helpful": rated.get((a["id"], a["by"])),
                "review": None if verdict is None else {
                    "passed": verdict["passed"], "kind": verdict["kind"], "reason": verdict["reason"], "at": verdict["at"],
                    "failed": [c["name"] for c in verdict["criteria"] if not c["met"]]},
                "triage": None if a["id"] not in triaged else {"test": triaged[a["id"]]["test"],
                                                               "overruled": triaged[a["id"]]["overruled"]},
            })
        for answer_id in {answer["id"] for answer in answers}:
            for c in (verdicts.get(answer_id) or {}).get("criteria", []):
                counts = criteria.setdefault(c["name"], {"met": 0, "of": 0})
                counts["met"] += c["met"]
                counts["of"] += 1
        reviewed = [answer for answer in answers if answer["review"]]
        body = {
            "scope": "all" if root else "own", "answers": answers, "criteria": criteria,
            "totals": {"answers": len(answers), "reviewed": len(reviewed), "passed": sum(a["review"]["passed"] for a in reviewed),
                       "unhelpful": sum(a["helpful"] is False for a in answers)},
        }
        if root:
            nights = sorted(self.state.items("review-summary").values(), key=lambda s: s["at"], reverse=True)[:30]
            body["nights"] = [{key: night.get(key) for key in ("at", "reviewed", "passed", "sampled", "sampledPassed", "failedToJudge", "warning")}
                              for night in nights]
            body["askers"] = sorted({a["by"] for a in self.state.items("asked").values()})
            (agreed, compared), _ = online.agreement(self.state)
            body["judge"] = {"agreed": agreed, "compared": compared}  # on every answer ever triaged, not only those listed
        return body

    def review(self, asker, answer_id):
        """One answer in full, for a Root Admin or someone it was given to; to anyone else it does not exist."""
        who, role = asker
        given = [a for a in self.state.items("asked").values() if a["id"] == answer_id]
        saved = self.state.get("remembered", answer_id)
        if saved is None or (role != "ROOT_ADMIN" and not any(a["by"] == who for a in given)):
            raise NotFound("That answer is not available: answers are kept 30 days.")
        good = set(saved.get("goodSql", []))
        feedback = [f for f in self.state.items("feedback").values() if f["id"] == answer_id and (role == "ROOT_ADMIN" or f["by"] == who)]
        return {
            "id": answer_id, "question": saved["question"], "answer": saved["answer"], "dataAsOf": saved["dataAsOf"],
            "model": saved.get("model"), "seconds": saved.get("seconds"), "answeredAt": saved.get("answeredAt"),
            "totals": saved.get("totals"), "timedOut": saved.get("timedOut", False),
            "queries": [{"sql": sql, "ok": sql in good} for sql in saved.get("sql", [])],
            "grounding": grounding(saved), "flags": saved.get("flags", []), "unchecked": saved.get("unchecked", []),
            "rechecked": saved.get("rechecked", []), "review": self.state.get("review", answer_id),
            "triage": self.state.get("triage", answer_id),
            "feedback": [{"helpful": f["helpful"], "note": f.get("note", ""), "at": f["at"],
                          **({"by": f["by"]} if role == "ROOT_ADMIN" else {})} for f in sorted(feedback, key=lambda f: str(f["at"]))],
            "askedBy": sorted({a["by"] for a in given}) if role == "ROOT_ADMIN" else None,
        }

    def triage(self, asker, answer_id, test=None, sql="", overruled=()):
        """A Root Admin's call on one reviewed answer. `test` keeps it as an eval case: "answer", checked
        against `sql` (the agent's own last working query if none is given), or "limit", a question the
        agent should have declined. `overruled` names the judge's verdicts that were wrong; every criterion
        is kept as a label, so the judge can be measured against people on real answers. Triaging again
        replaces the earlier call, and drops the case it made if this one makes none."""
        who, role = asker
        if role != "ROOT_ADMIN":
            raise Forbidden("Only Root Admins can triage reviews.")
        saved, verdict = self.state.get("remembered", answer_id), self.state.get("review", answer_id)
        if saved is None or verdict is None:
            raise NotFound("That answer has no review to triage: answers are kept 30 days.")
        if test not in (None, "answer", "limit"):
            raise BadRequest("test is answer, limit or left out.")
        names = [c["name"] for c in verdict["criteria"]]
        unknown = sorted(set(overruled) - set(names))
        if unknown:
            raise BadRequest(f"The review has no criterion {unknown[0]}.")
        sql = (sql or "").strip() if test == "answer" else ""
        if test == "answer":
            sql = sql or (saved["goodSql"][-1] if saved.get("goodSql") else "")
            if not sql:
                raise BadRequest("This answer ran no query that worked; give the SQL that answers it.")
            try:
                agent.run_sql(self.lake.engine(), sql)
            except ValueError as error:
                raise BadRequest(f"That SQL does not run on the lake: {error}") from error
        at = datetime.now(timezone.utc)
        key = normalise(saved["question"])
        if test:
            self.state.put("test", key, {"question": saved["question"], "sql": sql, "kind": test, "reviewId": answer_id,
                                         "failed": [c["name"] for c in verdict["criteria"] if not c["met"]],
                                         "by": who, "at": at, "dataAsOf": saved["dataAsOf"]})
        elif (self.state.get("test", key) or {}).get("reviewId") == answer_id:
            self.state.drop("test", key)
        self.listed.pop("test", None)
        record = {"id": answer_id, "test": test, "sql": sql, "overruled": sorted(set(overruled)), "kind": verdict["kind"],
                  "judgeModel": verdict.get("model"), "by": who, "at": at.isoformat(),
                  "labels": [{"criterion": c["name"], "judge": c["met"], "met": c["met"] != (c["name"] in overruled)}
                             for c in verdict["criteria"]]}
        self.state.put("triage", answer_id, record)
        self.audit.record("LAKE_TRIAGED", who, answer_id, reason_code={"answer": "ANSWER_CASE", "limit": "LIMIT_CASE"}.get(test, "NO_CASE"),
                          details={"answerId": answer_id, "criteria": len(names), "overruled": len(record["overruled"])})
        return record


MAX_REVIEWS = 500  # answers listed at once; the rest are older and still counted by the nightly runs


def grounding(saved):
    """How the answer's numbers were checked against its queries' results."""
    if saved.get("unchecked"):
        return "unchecked"  # some still matched no result after the agent was sent back
    if saved.get("rechecked"):
        return "rechecked"  # sent back once to check a number, then all matched
    return "checked" if saved.get("goodSql") else "no query"


class BadRequest(Exception):
    status = 400


class NotFound(Exception):
    status = 404


class Forbidden(Exception):
    status = 403


class Auth:
    """Who is asking. Locally (LAKE_AGENT_AUTH=local) the X-Staff-Role header is trusted, as the other
    services' local profiles trust theirs. Otherwise the Cognito access token is verified here, and on every
    request User Management's authorization check says whether this sign-in may act and in what role. The
    agent asks with its own machine token (the lake-agent client), sends only the session's identifiers, and
    reuses no answer, so a disabled or demoted Admin is refused on their next request."""

    def __init__(self, env):
        self.local = env.get("LAKE_AGENT_AUTH") == "local"
        self.users = env.get("USER_MANAGEMENT_URL", "http://localhost:8081").rstrip("/")
        self.issuer = env.get("COGNITO_ISSUER_URI", "").rstrip("/")
        self.client_ids = {c.strip() for c in env.get("COGNITO_CLIENT_IDS", "").split(",") if c.strip()}
        self.token_uri = env.get("COGNITO_TOKEN_URI", "")
        self.machine_client = (env.get("LAKE_MACHINE_CLIENT_ID", ""), env.get("LAKE_MACHINE_CLIENT_SECRET", ""))
        self.scope = env.get("LAKE_MACHINE_SCOPE", "user-management/authorization.check")
        if not self.local:
            missing = [name for name, value in (
                ("COGNITO_ISSUER_URI", self.issuer), ("COGNITO_CLIENT_IDS", self.client_ids),
                ("COGNITO_TOKEN_URI", self.token_uri), ("LAKE_MACHINE_CLIENT_ID", self.machine_client[0]),
                ("LAKE_MACHINE_CLIENT_SECRET", self.machine_client[1])) if not value]
            if missing:  # names only, never values
                raise ValueError(f"Set {', '.join(missing)}, or LAKE_AGENT_AUTH=local for a local run.")
        self.jwks = None
        self.machine = None  # (access token, monotonic time to fetch a new one)
        self.machine_lock = threading.Lock()

    def staff(self, headers):
        """(who, role) for an Admin or Root Admin; anyone else is turned away."""
        if self.local:
            role = headers.get("X-Staff-Role", "ADMIN").upper()
            if role not in ADMIN_ROLES:
                raise Forbidden("Only Admins and Root Admins can ask the lake.")
            return headers.get("X-Staff-Id") or "local-" + role.lower(), role
        authorization = headers.get("Authorization", "")
        if not authorization.startswith("Bearer "):
            raise Unauthorised("Sign in again.")
        claims = self.verify(authorization[7:])
        return self.check(claims, headers.get("X-CRM-User-Initiated", "").lower() == "true")

    def verify(self, token):
        import jwt

        if self.jwks is None:
            self.jwks = jwt.PyJWKClient(f"{self.issuer}/.well-known/jwks.json", cache_keys=True)
        try:
            key = self.jwks.get_signing_key_from_jwt(token).key
            claims = jwt.decode(token, key, algorithms=["RS256"], issuer=self.issuer,
                                options={"verify_aud": False, "require": ["exp", "sub", "origin_jti", "auth_time"]})
        except jwt.PyJWKClientConnectionError as error:
            raise Unavailable("Sign-in could not be checked. Try again shortly.") from error
        except jwt.PyJWTError as error:
            raise Unauthorised("Sign in again.") from error
        # Only this app's staff access tokens: an ID token or a machine client's token has no sign-in session.
        if (claims.get("token_use") != "access" or claims.get("client_id") not in self.client_ids
                or not all(isinstance(claims.get(name), str) and claims[name].strip() for name in ("sub", "origin_jti"))
                or not isinstance(claims.get("auth_time"), int) or isinstance(claims.get("auth_time"), bool)):
            raise Unauthorised("Sign in again.")
        return claims

    def check(self, claims, user_initiated):
        """User Management's current answer for this sign-in: (CRM user id, role)."""
        from urllib.error import HTTPError, URLError
        from urllib.request import Request, urlopen

        body = json.dumps({"subject": claims["sub"], "originJti": claims["origin_jti"],
                           "authTime": datetime.fromtimestamp(claims["auth_time"], timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                           "activityEligible": True, "userInitiated": user_initiated}).encode()
        request = Request(f"{self.users}/internal/v1/authorization-checks", data=body, method="POST", headers={
            "Authorization": f"Bearer {self.machine_token()}", "Content-Type": "application/json"})
        try:
            with urlopen(request, timeout=5) as response:
                decision = json.loads(response.read())
        except HTTPError as error:  # not an answer about the user: never a sign-out
            if error.code == 401:
                with self.machine_lock:
                    self.machine = None  # fetch a new machine token next time
            raise Unavailable("Your role could not be checked. Try again shortly.") from error
        except (URLError, TimeoutError, ValueError) as error:
            raise Unavailable("Your role could not be checked. Try again shortly.") from error
        if not isinstance(decision, dict):
            raise Unavailable("Your role could not be checked. Try again shortly.")
        if decision.get("granted") is not True:
            if str(decision.get("denialReason") or "").startswith("SESSION_"):
                raise Unauthorised("Sign in again.")
            raise Forbidden("Only Admins and Root Admins can ask the lake.")
        if decision.get("accountStatus") != "ACTIVE" or decision.get("role") not in ADMIN_ROLES or not decision.get("userId"):
            raise Forbidden("Only Admins and Root Admins can ask the lake.")
        return decision["userId"], decision["role"]

    def machine_token(self):
        """The agent's client-credentials token, kept until a minute before it expires. Never logged."""
        import base64
        from urllib.error import HTTPError, URLError
        from urllib.parse import urlencode
        from urllib.request import Request, urlopen

        with self.machine_lock:
            if self.machine and self.machine[1] > time.monotonic():
                return self.machine[0]
            basic = base64.b64encode(":".join(self.machine_client).encode()).decode()
            request = Request(self.token_uri, method="POST",
                              data=urlencode({"grant_type": "client_credentials", "scope": self.scope}).encode(),
                              headers={"Authorization": f"Basic {basic}", "Content-Type": "application/x-www-form-urlencoded"})
            try:
                with urlopen(request, timeout=5) as response:
                    answer = json.loads(response.read())
                token, lifetime = answer["access_token"], int(answer.get("expires_in", 0))
            except (HTTPError, URLError, TimeoutError, ValueError, KeyError, TypeError) as error:
                raise Unavailable("Your role could not be checked. Try again shortly.") from error
            self.machine = (token, time.monotonic() + max(0, lifetime - 60))
            return token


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
            asker = app.auth.staff(self.headers)
            who = asker[0]
            path = url.path[len(PREFIX):]
            if method == "POST" and path == "/ask":
                body = self.body()
                history = [h for h in body.get("history", [])[-3:] if isinstance(h, str)] if isinstance(body.get("history"), list) else []
                wait = body.get("wait")
                return self.send(*app.start(str(body.get("question", "")), history,
                                            wait if isinstance(wait, (int, float)) and not isinstance(wait, bool) else None, asker))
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
            if method == "GET" and path == "/reviews":
                return self.send(200, app.reviews(asker, parse_qs(url.query).get("by", [None])[0]))
            if method == "POST" and path.startswith("/reviews/") and path.endswith("/triage"):
                body = self.body()
                overruled = body.get("overruled") or []
                if not isinstance(overruled, list) or not all(isinstance(name, str) for name in overruled):
                    raise BadRequest("overruled is a list of criterion names.")
                return self.send(200, app.triage(asker, path[len("/reviews/"):-len("/triage")], body.get("test"),
                                                 str(body.get("sql") or ""), overruled))
            if method == "GET" and path.startswith("/reviews/"):
                return self.send(200, app.review(asker, path[len("/reviews/"):]))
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


def tls_context():
    """A TLS 1.2+ server context with a new EC P-256 key and self-signed certificate, made at each start.

    The internal load balancer does not check target certificates, so this only has to exist. The PEM is
    written to a private temporary directory (0700, file 0600) just long enough to load, then deleted.
    """
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    from cryptography.x509.oid import NameOID

    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "lake-agent.alb-target")])
    now = datetime.now(timezone.utc)
    certificate = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
                   .serial_number(x509.random_serial_number())
                   .not_valid_before(now - timedelta(minutes=5)).not_valid_after(now + timedelta(days=825))
                   .sign(key, hashes.SHA256()))
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2  # the load balancer's target policy offers nothing newer
    with tempfile.TemporaryDirectory(prefix="alb-tls-") as directory:
        path = os.path.join(directory, "alb.pem")
        with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "wb") as pem:
            pem.write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                        serialization.NoEncryption()))
            pem.write(certificate.public_bytes(serialization.Encoding.PEM))
        context.load_cert_chain(path)
    return context


class TLSServer(ThreadingHTTPServer):
    """HTTPS for the internal load balancer. Each connection's handshake runs in its own request thread,
    not in the accepting loop, so a slow or stalled client cannot hold up everyone else's connections."""

    handshake_timeout = 10

    def __init__(self, address, handler_class, context):
        self.context = context
        super().__init__(address, handler_class)

    def finish_request(self, request, client_address):
        request.settimeout(self.handshake_timeout)
        try:
            connection = self.context.wrap_socket(request, server_side=True)
        except (ssl.SSLError, OSError):  # not TLS, a scanner, or gone: drop it quietly
            return
        try:
            connection.settimeout(None)  # as on the plain port once the handshake is done
            self.RequestHandlerClass(connection, client_address, self)
        finally:
            try:
                connection.shutdown(socket.SHUT_WR)
            except OSError:
                pass
            connection.close()


def serve(env, converse=None):
    app = App(env, converse)
    port = int(env.get("PORT", "8090"))
    server = ThreadingHTTPServer(("0.0.0.0", port), handler(app))
    # Audit events EventBridge did not take at the time are sent again every minute.
    threading.Thread(target=app.audit.sweep_forever, name="lake-audit-resend", daemon=True).start()
    if env.get("TLS_PORT"):
        secure = TLSServer(("0.0.0.0", int(env["TLS_PORT"])), handler(app), tls_context())
        threading.Thread(target=secure.serve_forever, name="lake-agent-tls", daemon=True).start()
        print(f"Lake agent HTTPS for the load balancer on :{secure.server_address[1]}", flush=True)
    print(f"Lake agent on :{port}, data as of {app.lake.version}", flush=True)
    server.serve_forever()

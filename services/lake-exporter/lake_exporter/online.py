"""Online evals: the rubric judge (rubric.py) on a sample of the answers Admins were really given.

Run nightly by `judge-online`. Live questions have no hand-written answer, so only the criteria that need
none are judged: the general ones for an answer, or for a decline; the question-specific ones in
rubric.SPECIFIC belong to the eval cases and are not used here.

Which answers are reviewed, from those remembered in the last 30 days and not reviewed yet:

- every one an Admin marked unhelpful, sent back to check a number, left with an unchecked number, that
  tripped a safety check, or that was cut short at the deadline;
- a fixed share of the rest (LAKE_REVIEW_SHARE, default 0.2), picked from the answer's id, so a rerun
  picks the same ones;
- at most LAKE_REVIEW_LIMIT (default 50) a run, the ones above first, so the cost has a ceiling.

An answer that ran no query that worked is judged as a decline; any other as an answer. A judge call that
fails leaves the answer unreviewed, to be tried again next run.

Each run stores a summary under "review-summary", keyed by when it ran. The answers reviewed because of a sign
of trouble fail more often than most, so the pass rate that stands for all answers, and the one the
warning (LAKE_REVIEW_ALERT, default 0.7) is checked against, counts the random share only.

A Root Admin can triage a reviewed answer on the Answer reviews page (server.py): keep it as an eval case,
and say which of the judge's verdicts were wrong. `agreement` measures the judge against those calls.
"""
import hashlib
from datetime import datetime, timezone

from . import ai_metrics, rubric

REVIEW_TTL = 30 * 24 * 3600  # as long as the answer itself is remembered
PRIORITY = ("unhelpful", "rechecked", "unchecked", "safety check", "timed out")
MIN_FOR_ALERT = 5  # fewer random answers than this say too little to warn on


def sampled(answer_id, share):
    return int(hashlib.sha256(answer_id.encode()).hexdigest()[:8], 16) / 0xFFFFFFFF < share


def reason(answer_id, saved, unhelpful, share):
    """Why this answer should be reviewed, or None."""
    if answer_id in unhelpful:
        return "unhelpful"
    if saved.get("rechecked"):
        return "rechecked"
    if saved.get("unchecked"):
        return "unchecked"
    if saved.get("flags"):
        return "safety check"
    if saved.get("timedOut"):
        return "timed out"
    return "sample" if sampled(answer_id, share) else None


def due(store, share=0.2, limit=50):
    """(answer id, remembered answer, reason) to review this run, most telling first."""
    reviewed = store.items("review")
    unhelpful = {record["id"] for record in store.items("feedback").values() if not record.get("helpful")}
    found = []
    for answer_id, saved in store.items("remembered").items():
        if answer_id in reviewed:
            continue
        why = reason(answer_id, saved, unhelpful, share)
        if why:
            found.append((answer_id, saved, why))
    found.sort(key=lambda item: (item[2] == "sample", PRIORITY.index(item[2]) if item[2] in PRIORITY else 0, item[0]))
    return found[:limit]


def kind(saved):
    return "answer" if saved.get("goodSql") else "limit"


def review(saved, why, converse, model=rubric.JUDGE_MODEL, now=None):
    """The judge's verdict on each criterion that applies; raises if the judge cannot be reached or read."""
    as_kind = kind(saved)
    criteria = []
    judged = ai_metrics.Calls("lake-judge", model)  # one metric line per judge call
    for name, criterion in rubric.ANSWER if as_kind == "answer" else rubric.LIMIT:
        try:
            met, why_met = rubric.judge_one(judged.wrap(converse), model, saved.get("question", ""), saved.get("answer", ""),
                                            criterion)
        except Exception as error:  # a reply holding no verdict is blocked; anything else, a fallback
            judged.close("blocked" if isinstance(error, ValueError) else "fallback")
            raise
        judged.close()
        criteria.append({"name": name, "met": met, "why": why_met})
    return {"kind": as_kind, "reason": why, "model": model, "at": (now or datetime.now(timezone.utc)).isoformat(),
            "criteria": criteria, "passed": all(c["met"] for c in criteria)}


def run(store, converse, share=0.2, limit=50, model=rubric.JUDGE_MODEL, now=None):
    """Reviews what is due and stores each verdict under "review"; returns (verdicts, answers that failed to be judged)."""
    verdicts, failed = [], 0
    for answer_id, saved, why in due(store, share, limit):
        try:
            verdict = review(saved, why, converse, model, now)
        except Exception as error:  # the next run tries it again
            print(f"review failed {type(error).__name__}", flush=True)
            failed += 1
            continue
        store.put("review", answer_id, verdict, REVIEW_TTL)
        verdicts.append(verdict)
    return verdicts, failed


def summarise(verdicts, failed, now=None):
    """What one run found: how many passed every criterion, overall and in the random share, and per criterion."""
    sample = [v for v in verdicts if v["reason"] == "sample"]
    criteria, reasons = {}, {}
    for verdict in verdicts:
        reasons[verdict["reason"]] = reasons.get(verdict["reason"], 0) + 1
        for criterion in verdict["criteria"]:
            counts = criteria.setdefault(criterion["name"], {"met": 0, "of": 0})
            counts["met"] += criterion["met"]
            counts["of"] += 1
    return {"at": (now or datetime.now(timezone.utc)).isoformat(), "reviewed": len(verdicts),
            "passed": sum(v["passed"] for v in verdicts), "sampled": len(sample), "sampledPassed": sum(v["passed"] for v in sample),
            "failedToJudge": failed, "reasons": reasons, "criteria": criteria}


def warning(summary, threshold=0.7):
    """A line to log when the random share's pass rate is below the threshold, or None."""
    if summary["sampled"] < MIN_FOR_ALERT:
        return None
    rate = summary["sampledPassed"] / summary["sampled"]
    if rate >= threshold:
        return None
    return (f"WARNING online review: {rate:.0%} of {summary['sampled']} sampled answers passed every criterion, "
            f"below {threshold:.0%}")


def nightly(store, converse, share=0.2, limit=50, threshold=0.7, model=rubric.JUDGE_MODEL, now=None):
    """One run of `judge-online`: review, then keep and return the summary and any warning."""
    now = now or datetime.now(timezone.utc)
    verdicts, failed = run(store, converse, share, limit, model, now)
    summary = summarise(verdicts, failed, now)
    summary["warning"] = warning(summary, threshold)
    store.put("review-summary", now.isoformat(), summary)
    return summary


def agreement(store):
    """How often the judge's verdicts match Root Admins' on the answers they triaged: (agreed, compared)
    overall, and per criterion. Only answers someone chose to triage count, mostly failures, so this says
    more about how far to trust the judge's failures than its passes."""
    totals, per = [0, 0], {}
    for record in store.items("triage").values():
        for label in record.get("labels", []):
            agreed = label["judge"] == label["met"]
            totals[0] += agreed
            totals[1] += 1
            counts = per.setdefault(label["criterion"], [0, 0])
            counts[0] += agreed
            counts[1] += 1
    return tuple(totals), {name: tuple(counts) for name, counts in per.items()}

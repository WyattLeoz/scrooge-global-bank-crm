"""Earlier questions like the one being asked, with SQL known to answer them, for the agent to start from.

The pool is the golden questions (hand-checked SQL) and the tests staff kept ("Save as test", or a Root Admin's
triage). It holds tens of questions, not millions, so word overlap ranks them well enough: no embeddings, no
vector store. When rephrasings start to miss ("double charged" against "charged twice"), embeddings can replace
`_words` behind the same `similar`.
"""
import re

from . import golden

# Words every question shares, which say nothing about what it asks.
STOP = set("a an and any are as at be by can do does each for from give have how i in is it list me much many of on "
           "or per pls please show tell that the their them there these this those to was we were what when where "
           "which who why with you".split())


def normalise(question):
    return " ".join(re.sub(r"[^\w\s%$.-]", " ", question.lower()).split())


def _words(question):
    """Content words cut to their first five letters, a crude stem: close, closed and closing meet, and so do
    category and categories."""
    return {word[:5] for word in (w.strip(".-") for w in normalise(question).split()) if word and word not in STOP}


def pool(tests=()):
    """Golden questions and the saved tests, as {question, sql}; declines and tests without SQL are left out."""
    found = [{"question": g.question, "sql": g.sql} for g in golden.QUESTIONS]
    found += [{"question": t["question"], "sql": t["sql"]} for t in tests
              if t.get("kind", "answer") == "answer" and (t.get("sql") or "").strip()]
    return found


def similar(question, candidates, limit=3, minimum=0.3, exclude_sql=""):
    """Up to `limit` (question, sql) pairs from `candidates` sharing at least two words with the question and
    scoring at least `minimum` (twice the shared words over both questions' words), best first. A missed
    example costs little and a misleading one costs a wrong turn, so the bar is high: questions that only
    share "client" and "dispute" stay apart. Never the question itself, nor an example whose SQL is
    `exclude_sql`: an eval case must not be shown its own answer."""
    asked, own = _words(question), normalise(question)
    excluded = " ".join(exclude_sql.split()).lower()
    scored = []
    for candidate in candidates:
        sql = " ".join(candidate["sql"].split()).lower()
        if normalise(candidate["question"]) == own or (excluded and sql == excluded):
            continue
        theirs = _words(candidate["question"])
        shared = len(asked & theirs)
        score = 2 * shared / (len(asked) + len(theirs)) if shared >= 2 else 0.0
        if score >= minimum:
            scored.append((score, sql, candidate["question"], candidate["sql"].strip()))
    scored.sort(key=lambda item: -item[0])
    chosen, seen = [], set()
    for _, sql, earlier, text in scored:  # the same SQL saved under two wordings is shown once
        if sql not in seen and len(chosen) < limit:
            seen.add(sql)
            chosen.append((earlier, text))
    return chosen

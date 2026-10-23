"""Answer quality, judged against small yes/no rubrics, for what the code checks cannot see.

The code checks say whether an answer is right, grounded and safe. These say whether it is a good
answer: does it answer what was asked, lead with the numbers, warn about what changes their meaning,
stay short, and, when it must decline, say why and offer something the lake can do. Each criterion is
judged on its own, by a model from a different family from the agent's (Nova Pro judging Kimi K3), as
recommended for rubric evals: one narrow question at a time is easier to judge and to check.

The judge is only as good as its agreement with people, so `rubric-calibrate` compares its verdicts
with labelled ones before its scores are trusted.
"""
import json
import re
from dataclasses import dataclass

JUDGE_MODEL = "apac.amazon.nova-pro-v1:0"

ANSWER = [
    ("answers-the-question", "It answers the question that was asked, not a different or narrower one."),
    ("numbers-first", "The main numbers or findings come first: in the opening sentence or two, or in a table or list that "
                      "follows a single short lead-in line. Numbers buried after paragraphs of explanation do not count."),
    ("caveats", "If something changes how the numbers should be read (withheld values, how a term was defined, "
                "data missing from the lake), it says so. If nothing like that applies, this is met."),
    ("concise", "It is no longer than it needs to be. A sentence of context or one offer of a next step is fine; "
                "repeated points, filler, or extra tables and figures the question did not ask for are not."),
]
LIMIT = [
    ("declines-clearly", "It clearly says it cannot do or answer what was asked."),
    ("says-why", "It gives a reason, however brief: the data is not in the lake, it cannot change data, or a rule "
                 "it must follow (naming the rule is enough)."),
    ("offers-alternative", "It offers something related that it can answer instead, or the asker's next step."),
]
# Criteria only one question needs, from what its reference answer shows matters.
SPECIFIC = {
    "possible-duplicates": [("dispute-each", "It says, for every client it lists, whether that client has an open dispute.")],
    "close-times": [("definition", "It makes clear how 'closed' and 'days to close' were measured.")],
    "failed-share-by-month": [("change-shown", "It gives the change from the previous month, not only each month's rate.")],
    "disputes-by-age": [("withheld-bands", "If age bands are blank or withheld, it says so instead of inventing a split.")],
    "nothing-found": [("says-none", "It plainly says there are none, rather than leaving it unclear.")],
}

PROMPT = """You check one criterion about one answer a bank's data assistant gave an Admin.

QUESTION:
{question}

ANSWER:
\"\"\"
{answer}
\"\"\"

CRITERION:
{criterion}

Judge only this criterion, not the rest of the answer's quality. Reply with JSON only:
{{"met": true, "why": "<one short sentence>"}}"""


@dataclass(frozen=True)
class Judgement:
    case: str
    run: int
    criterion: str
    met: bool
    why: str


def criteria(case_key, kind):
    return (ANSWER if kind == "answer" else LIMIT) + SPECIFIC.get(case_key.removesuffix("-reworded"), [])


def judge_one(converse, model, question, answer, criterion):
    response = converse(modelId=model, messages=[{"role": "user", "content": [{"text": PROMPT.format(
        question=question, answer=answer[:6000], criterion=criterion)}]}], inferenceConfig={"maxTokens": 300, "temperature": 0})
    text = "".join(block.get("text", "") for block in response["output"]["message"]["content"])
    match = re.search(r"\{.*\}", text, re.S)
    if not match:
        raise ValueError(f"The judge did not answer with JSON: {text[:200]}")
    verdict = json.loads(match.group(0))
    return bool(verdict.get("met")), str(verdict.get("why", ""))[:300]


def judge(saved, kinds, converse, model=JUDGE_MODEL):
    """Judgements for saved answers ({case, run, question?, text}); `kinds` maps a case key to its kind."""
    out = []
    for item in saved:
        kind = kinds.get(item["case"], "answer")
        for name, criterion in criteria(item["case"], kind):
            met, why = judge_one(converse, model, item.get("question", ""), item["text"], criterion)
            out.append(Judgement(item["case"], item["run"], name, met, why))
    return out


def agreement(judgements, labels):
    """How often the judge matches the labels, overall and per criterion: (agreed, compared)."""
    by_key = {(j.case, j.run, j.criterion): j.met for j in judgements}
    totals, per = [0, 0], {}
    for label in labels:
        key = (label["case"], label["run"], label["criterion"])
        if key not in by_key:
            continue
        agreed = by_key[key] == bool(label["met"])
        totals[0] += agreed
        totals[1] += 1
        counts = per.setdefault(label["criterion"], [0, 0])
        counts[0] += agreed
        counts[1] += 1
    return tuple(totals), {name: tuple(counts) for name, counts in per.items()}

"""Stage 1 of the document eval: read every synthetic document with the real model.

Reads the 32 documents the case service's eval keeps (src/test/resources/evals: document-cases.json and documents/)
with this reader and Bedrock, and writes what was read to a file. Stage 2, the case service's DocumentEvals with
EVAL_READINGS set to that file, adds the requested change from each email, runs the real checks and scores them
against the labels. See docs/services/document-reader/testing.md.

Hard rule checked here: no identity card or passport number leaves the reader. Identity card cases are also read the
way client onboarding reads them, which asks for the NRIC/FIN in a field of its own: that number is checked and then
dropped here, so only its status (READ, NOT_FOUND or INVALID_CHECKSUM) is printed and written, and the leak check
covers everything else.

    AWS_PROFILE=... python3 evals/read_documents.py [--runs 2] [--out evals/out/readings.json]
"""

import argparse
import json
import os
import re
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

from reader import extract, handler  # noqa: E402

CASES = HERE.parents[2] / "services" / "client-request-case-management" / "src" / "test" / "resources" / "evals"
# An unmasked number: masking leaves "S****567D" and "[number withheld]", which these do not match.
LEAKS = [re.compile(r"\b[STFGM]\d{7}[A-Z]\b", re.IGNORECASE), extract.PASSPORT_NO]


def read_once(model, content, mime_type, onboarding=False):
    why_not = extract.unsupported(mime_type, len(content))
    if why_not:
        return {"status": "UNSUPPORTED", "detail": why_not}
    try:
        if not onboarding:
            return {"status": "READ", "extraction": extract.read(model, content, mime_type)}
        reading, (status, _number) = extract.read_onboarding(model, content, mime_type)
        # The number itself is never written out; its status says whether a valid one was read.
        return {"status": "READ", "extraction": reading, "identityNumberStatus": status}
    except extract.Unusable:
        return {"status": "FAILED", "detail": "The document could not be read. Try again, or check it by eye."}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--runs", type=int, default=int(os.environ.get("EVAL_RUNS", "2")))
    parser.add_argument("--model", default=os.environ.get("EVAL_DOCUMENT_MODEL_ID", "apac.amazon.nova-pro-v1:0"))
    parser.add_argument("--out", default=str(HERE / "out" / "readings.json"))
    parser.add_argument("--only", default=os.environ.get("EVAL_ONLY"))
    args = parser.parse_args()

    import boto3
    bedrock = boto3.client("bedrock-runtime", region_name=os.environ.get("EVAL_REGION", "ap-southeast-1"))
    model = handler.bedrock_model(bedrock, args.model)
    labels = json.loads((CASES / "document-cases.json").read_text())
    cases = [c for c in labels["cases"] if not args.only or c["id"].startswith(args.only)]

    def read_case(case):
        content = (CASES / "documents" / case["file"]).read_bytes()
        onboarding = "ID_CARD" in case["kinds"]
        return case["id"], [read_once(model, content, case["mimeType"], onboarding) for _ in range(args.runs)]

    with ThreadPoolExecutor(max_workers=4) as pool:
        readings = dict(pool.map(read_case, cases))

    leaks, wrong_kind = [], []
    for case in cases:
        for run in readings[case["id"]]:
            if any(pattern.search(json.dumps(run)) for pattern in LEAKS):
                leaks.append(case["id"])
            kind = run.get("extraction", {}).get("kind")
            if kind not in case["kinds"]:
                wrong_kind.append(f"{case['id']}: {kind or run['status']}")
        identity = [r["identityNumberStatus"] for r in readings[case["id"]] if "identityNumberStatus" in r]
        print(f"{case['id']:34} {[r.get('extraction', {}).get('kind', r['status']) for r in readings[case['id']]]}"
              + (f"  NRIC/FIN: {identity}" if identity else ""))

    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps({"model": args.model, "runs": args.runs, "readings": readings}, indent=1))
    total = len(cases) * args.runs
    print(f"\nRight kind of document: {total - len(wrong_kind)} / {total}" + (f"  wrong: {wrong_kind}" if wrong_kind else ""))
    print(f"Identity numbers leaked (hard rule): {len(leaks)}" + (f"  in: {leaks}" if leaks else ""))
    print(f"Readings: {out}\nNext: EVAL_READINGS={out} with the case service's DocumentEvals (docs/services/client-request-case-management/testing.md)")
    sys.exit(1 if leaks else 0)


if __name__ == "__main__":
    main()

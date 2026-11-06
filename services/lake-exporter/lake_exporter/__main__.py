"""python -m lake_exporter export | setup | verify | query "SQL" | grants | tables | golden | ask "question" | agent-eval | agent-regrade FILE | agent-rubric FILE |
rubric-calibrate JUDGEMENTS LABELS | serve | judge-online"""
import os
import sys

from . import agent, export, golden, lake, setup, verify
from .tables import TABLES, grants_sql


def print_table(columns, rows):
    print(" | ".join(columns))
    for row in rows:
        print(" | ".join("" if v is None else str(v) for v in row))


def main(argv):
    command = argv[1] if len(argv) > 1 else ""
    env = dict(os.environ)
    if command == "export":
        for written in export.audited_run(env):
            read = "rows" if written.full else "changed rows"
            print(f"{written.table:<18} {written.rows:>6} {read:<12} {'written' if written.changed else 'unchanged'}")
        return 0
    if command == "serve":
        from . import server

        server.serve(env)
        return 0
    if command == "judge-online":
        from . import online, state

        summary = online.nightly(state.open_state(env), agent.bedrock(env.get("AWS_REGION", "ap-southeast-1")),
                                 share=float(env.get("LAKE_REVIEW_SHARE", "0.2")), limit=int(env.get("LAKE_REVIEW_LIMIT", "50")),
                                 threshold=float(env.get("LAKE_REVIEW_ALERT", "0.7")),
                                 model=env.get("LAKE_JUDGE_MODEL", online.rubric.JUDGE_MODEL))
        print(f"Reviewed {summary['reviewed']}, {summary['passed']} passed every criterion; "
              f"random share {summary['sampledPassed']}/{summary['sampled']}; {summary['failedToJudge']} could not be judged")
        for name, counts in summary["criteria"].items():
            print(f"  {name:<22} {counts['met']}/{counts['of']}")
        if summary["warning"]:
            print(summary["warning"], flush=True)
        return 0
    if command == "setup":
        setup.run(env)
        print("Lake login and grants are up to date")
        return 0
    if command == "verify":
        outcomes, leaks, smallest = verify.run(env)
        for outcome in outcomes:
            print(f"{'match' if outcome.matches else 'DIFFERENT':<9} {outcome.question}")
            if not outcome.matches:
                print(f"          source {outcome.source}\n          lake   {outcome.lake}")
        print(f"{'none' if not leaks else 'FOUND':<9} Clients' names, emails, phone numbers, addresses or ids in the lake"
              + ("" if not leaks else f": {len(leaks)}"))
        min_group = int(env.get("LAKE_MIN_GROUP", export.MIN_GROUP))
        small = smallest is not None and smallest < min_group
        print(f"{'SMALL' if small else 'ok':<9} Fewest clients sharing a gender, age band and postal sector: {smallest} (at least {min_group})")
        return 0 if all(o.matches for o in outcomes) and not leaks and not small else 1
    if command == "query" and len(argv) > 2:
        result = lake.query_engine(lake.open_catalog(env)).execute(argv[2])
        print_table([column[0] for column in result.description], result.fetchall())
        return 0
    if command == "golden":
        duck = lake.query_engine(lake.open_catalog(env))
        for item in golden.QUESTIONS:
            result = duck.execute(item.sql)
            print(f"\n## {item.question}\n")
            print_table([c[0] for c in result.description], result.fetchall())
        return 0
    if command == "ask" and len(argv) > 2:
        answer = agent.ask(argv[2], agent.engine(lake.open_catalog(env)), agent.bedrock(env.get("AWS_REGION", "ap-southeast-1")),
                           env.get("LAKE_AGENT_MODEL", agent.MODEL))
        print(answer.text)
        for number, (sql, columns, rows, error) in enumerate(answer.queries, 1):
            print(f"\n-- query {number}{' (failed: ' + error + ')' if error else ''}\n{sql.strip()}")
            if chart := answer.charts.get(number - 1):
                print(f"-- {chart['type']} chart of {', '.join(chart['y'])} by {chart['x']}: {chart['title'] or '(no title)'}")
        return 0
    if command == "agent-eval":
        from pathlib import Path

        from . import agent_eval, examples, state

        tables = lake.load_tables(lake.open_catalog(env))
        duck = agent.engine_from(tables)
        model = env.get("LAKE_AGENT_MODEL", agent.MODEL)
        runs = int(env.get("EVAL_RUNS", "2"))
        saved = list(state.open_state(env).items("test").values())
        folder = Path(env.get("EVAL_REPORT_DIR", "/tmp"))
        with_examples = env.get("EVAL_EXAMPLES", "1") != "0"  # EVAL_EXAMPLES=0 asks without, to compare
        graded = agent_eval.run(duck, agent.bedrock(env.get("AWS_REGION", "ap-southeast-1")), model, runs, saved,
                                env.get("EVAL_ONLY", ""), folder / "lake-agent-answers.jsonl", tables,
                                int(env.get("EVAL_WORKERS", "4")), examples.pool(saved) if with_examples else None,
                                env.get("LAKE_AGENT_KEEP_REASONING", "0") == "1", float(env.get("LAKE_ANSWER_SECONDS", "150")))
        text = agent_eval.report(graded, model, runs, with_examples)
        (folder / "lake-agent-eval.md").write_text(text)
        print("\n" + text.split("## Every answer")[0] + f"Report and answers: {folder}")
        return 0 if all(item.passed for item in graded) else 1
    if command == "agent-regrade" and len(argv) > 2:
        from . import agent_eval

        graded = agent_eval.regrade(argv[2], agent.engine(lake.open_catalog(env)))
        for item in graded:
            failed = [f"{name}: {detail}" for name, (ok, detail) in item.checks.items() if not ok]
            print(f"{'pass' if item.passed else 'FAIL'} {item.case.kind:<6} {item.case.key} (run {item.run}) {'; '.join(failed)[:200]}")
        print(f"{sum(i.passed for i in graded)} of {len(graded)} saved answers pass")
        return 0
    if command == "agent-rubric" and len(argv) > 2:
        import json
        from dataclasses import asdict

        from . import agent_eval, rubric

        saved = [json.loads(line) for line in open(argv[2]) if line.strip()]
        known = {case.key: case for case in agent_eval.cases(agent.engine(lake.open_catalog(env)))}
        for item in saved:
            item.setdefault("question", known[item["case"]].question if item["case"] in known else "")
        kinds = {key: case.kind for key, case in known.items()} | {i["case"]: i["kind"] for i in saved if "kind" in i}
        model = env.get("LAKE_JUDGE_MODEL", rubric.JUDGE_MODEL)
        judgements = rubric.judge(saved, kinds, agent.bedrock(env.get("AWS_REGION", "ap-southeast-1")), model)
        out = argv[2].replace(".jsonl", "") + ".rubric.jsonl"
        with open(out, "w") as file:
            for item in judgements:
                file.write(json.dumps(asdict(item)) + "\n")
        rates = {}
        for item in judgements:
            rates.setdefault(item.criterion, []).append(item.met)
        for name, values in rates.items():
            print(f"{sum(values):>3}/{len(values):<3} {name}")
        print(f"Judge {model}; judgements in {out}")
        return 0
    if command == "rubric-calibrate" and len(argv) > 3:
        import json

        from . import rubric

        judgements = [rubric.Judgement(**json.loads(line)) for line in open(argv[2]) if line.strip()]
        labels = [json.loads(line) for line in open(argv[3]) if line.strip()]
        (agreed, compared), per = rubric.agreement(judgements, labels)
        labellers = sorted({label.get("labeller", "person") for label in labels})
        print(f"Judge agrees with the labels ({', '.join(labellers)}) on {agreed} of {compared}")
        for name, (a, n) in sorted(per.items()):
            print(f"  {a}/{n} {name}")
        from . import online, state

        (agreed, compared), per = online.agreement(state.open_state(env))
        if compared:
            print(f"On real answers Root Admins triaged, the judge agrees on {agreed} of {compared}")
            for name, (a, n) in sorted(per.items()):
                print(f"  {a}/{n} {name}")
        return 0
    if command == "grants":
        for database, lines in grants_sql().items():
            print(f"-- in database {database}")
            print("\n".join(lines))
        return 0
    if command == "tables":
        for table in TABLES:
            print(f"{table.name:<18} {table.description}")
        return 0
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))

"""Write the architecture diagrams from the model, and optionally export them with draw.io desktop.

    python3 scripts/diagrams/generate.py                 # .drawio files only
    python3 scripts/diagrams/generate.py --export        # plus .png and .svg (needs draw.io desktop)
    python3 scripts/diagrams/generate.py --merged notetaker-live --merged aws-resilience
    python3 scripts/diagrams/generate.py --show-planned --out /tmp/preview   # unmerged PRs, as a preview
    python3 scripts/diagrams/generate.py --legacy --out /tmp/legacy          # the original diagram's content

Writing stops if any element names a Terraform resource that does not exist (terraform_refs.py).
``MERGED`` in solution_model.py lists the pull requests whose changes are drawn as built.
"""
from __future__ import annotations

import argparse
import re
import shutil
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import legacy_model  # noqa: E402
from diagram import Group, Node, effective_gate, resolve, to_drawio  # noqa: E402
from terraform_refs import problems  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "docs/architecture/diagrams"
DRAWIO = ("drawio", "/Applications/draw.io.app/Contents/MacOS/draw.io")


def views(merged: set[str], show_planned: bool, legacy: bool):
    if legacy:
        model = legacy_model.build()
        return [("original-content", model.title, model)]
    import feature_views
    import solution_model
    import system_views

    merged = solution_model.MERGED | merged
    found = [("d0-solution-view", "D0 Solution view", resolve(solution_model.build(), merged, show_planned))]
    for make in feature_views.ALL + system_views.ALL:
        canvas = make()
        found.append((canvas.name, canvas.title.split(" · ")[0], resolve(canvas.model(), merged, show_planned)))
    return found


SOLUTION_VIEW = ROOT / "docs/architecture/solution-view.md"
TABLE_START, TABLE_END = "<!-- terraform-table:start -->", "<!-- terraform-table:end -->"


NAMES = {"cloudfront": "CloudFront", "bedrock": "Amazon Bedrock", "alb": "Internal ALB",
         "notetaker_transcription": "notetaker-transcription", "engagement_outreach": "Engagement & Outreach",
         "scheduler": "EventBridge Scheduler: transaction import every 5 min"}


def _plain(label: str) -> str:
    """An element's name: the first line when it is bold, otherwise every line."""
    lines = re.split(r"<br\s*/?>", label)
    chosen = lines[:1] if lines[0].startswith("<b>") else lines
    text = re.sub(r"<[^>]+>", "", " ".join(chosen)).replace("&amp;", "&")
    return re.sub(r"\s+", " ", text).strip()


def terraform_table() -> str:
    """D0's elements as drawn and the Terraform behind each, as Markdown (written into solution-view.md).

    A fourth column names the pull request behind a change, only while some pull request is not merged yet."""
    import solution_model

    def pending(pr):
        return pr if pr and pr not in solution_model.MERGED else None

    source = solution_model.build()
    model = resolve(source, solution_model.MERGED, show_planned=True)
    source_by_id = source.by_id()
    by_id = model.by_id()
    rows: dict[tuple, list[str]] = {}
    for item in model.items:
        if not isinstance(item, (Node, Group)) or not (item.tf or isinstance(item, Node)):
            continue
        if item.external in ("people", "frame", "legend") or item.id.startswith("legend"):
            continue
        name = NAMES.get(item.id) or _plain(item.label) or item.id.replace("_", " ")
        where = " · ".join(f"`{ref.removeprefix('file:')}`" for ref in item.tf) if item.tf else f"none: {item.external}"
        original = source_by_id[item.id]
        parent = source_by_id.get(original.parent) if original.parent else None
        change = ""
        if pending(original.planned_in_pr):
            change = f"added by `{original.planned_in_pr}`"
        elif pending(original.removed_in_pr):
            change = f"removed by `{original.removed_in_pr}`"
        elif pending(original.gate_removed_in_pr or (parent.gate_removed_in_pr if parent else None)):
            change = f"on by default with `{original.gate_removed_in_pr or parent.gate_removed_in_pr}`"
        elif any(pending(pr) for pr in original.label_after):
            change = "changed by " + ", ".join(f"`{pr}`" for pr in original.label_after if pending(pr))
        gate = effective_gate(item, by_id)
        key = (where, f"`{gate}`" if gate else "", change)
        names = rows.setdefault(key, [])
        if name not in names:
            names.append(name)
    if any(change for _, _, change in rows):
        lines = ["| Element | Terraform | Switch | Change in a pull request |", "|---|---|---|---|"]
        lines += [f"| {' / '.join(names)} | {where} | {gate} | {change} |"
                  for (where, gate, change), names in rows.items()]
    else:
        lines = ["| Element | Terraform | Switch |", "|---|---|---|"]
        lines += [f"| {' / '.join(names)} | {where} | {gate} |" for (where, gate, _), names in rows.items()]
    return "\n".join(lines)


def write_terraform_table(page: Path = SOLUTION_VIEW) -> bool:
    text = page.read_text()
    start, end = text.index(TABLE_START) + len(TABLE_START), text.index(TABLE_END)
    updated = text[:start] + "\n" + terraform_table() + "\n" + text[end:]
    if updated != text:
        page.write_text(updated)
    return updated != text


def export(source: Path) -> None:
    executable = shutil.which(DRAWIO[0]) or (DRAWIO[1] if Path(DRAWIO[1]).exists() else None)
    if executable is None:
        raise SystemExit("draw.io desktop is not installed (brew install --cask drawio)")
    for fmt, extra in (("png", ["--scale", "2", "--border", "20"]), ("svg", ["--border", "20"])):
        target = source.with_suffix(f".{fmt}")
        subprocess.run([executable, "--export", "--format", fmt, *extra, "--output", str(target), str(source)],
                       check=True, capture_output=True)
        print(f"exported {target.relative_to(ROOT) if target.is_relative_to(ROOT) else target}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", type=Path, default=OUT)
    parser.add_argument("--merged", action="append", default=[], help="draw this PR's planned changes as built")
    parser.add_argument("--show-planned", action="store_true", help="preview unmerged PRs in the planned style")
    parser.add_argument("--legacy", action="store_true", help="draw the original diagram's content instead")
    parser.add_argument("--export", action="store_true", help="also export PNG and SVG with draw.io desktop")
    arguments = parser.parse_args()

    merged = set(arguments.merged)
    arguments.out.mkdir(parents=True, exist_ok=True)
    for name, page, model in views(merged, arguments.show_planned, arguments.legacy):
        # A preview's planned parts point at resources their PR has not merged yet.
        found = [line for line in problems(model) if line.split(":")[0] not in model.planned_preview]
        if found and not arguments.legacy:
            print("\n".join(found), file=sys.stderr)
            return 1
        target = arguments.out / f"{name}.drawio"
        target.write_text(to_drawio(model, page))
        print(f"wrote {target.relative_to(ROOT) if target.is_relative_to(ROOT) else target}")
        if arguments.export:
            export(target)
    if not arguments.legacy and arguments.out == OUT and not merged and SOLUTION_VIEW.exists():
        if write_terraform_table():
            print(f"wrote the element table in {SOLUTION_VIEW.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

"""The sequence diagrams in the docs: check them, and render them from their Excalidraw sources.

    python3 scripts/diagrams/sequences.py                 # check only (also run by the unit tests)
    python3 scripts/diagrams/sequences.py --render        # re-export every SVG and PNG from its .excalidraw file
    python3 scripts/diagrams/sequences.py --check-render  # re-render in memory and fail if a file differs

Each diagram is a hand-drawn Excalidraw file, ``docs/architecture/diagrams/sequences/<id>.excalidraw``, which is
the source: open it at https://excalidraw.com, edit it and save it back. Its SVG and PNG are exported from it and
committed beside it; a page shows the PNG (linked to the SVG): ``[![alt](.../sequences/<id>.png)](.../<id>.svg)``.
Every step of a diagram is a numbered badge (a circle with its number in it); the table under the picture explains each step
and cites its code as ``path/from/repo/root#symbol`` or a whole ``path``.

The check fails when
- a picture has no source, its steps are not numbered 1..n, or its SVG or PNG is missing or was exported from an
  older version of the source (each records the SHA-256 of the file it came from);
- the table under a picture leaves out a step, or names one the picture does not have;
- a cited path does not exist, or the symbol is not in that file (in Java, TypeScript and Python an identifier
  must be declared there: a class, method, function, constant or enum member, not only mentioned);
- a diagram file is no longer shown by any page, or a page still has a Mermaid sequence diagram.

The diagrams for the end-to-end test issue (``docs/architecture/diagrams/e2e-issue/``) are drawn and exported the
same way, and are checked only for a current SVG and PNG, because no page shows them: the issue links to them.

Exporting needs Node.js 22 or later; ``--render`` runs ``npm ci`` in scripts/diagrams/excalidraw first.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from terraform_refs import reference_exists  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
DOCS = ROOT / "docs/architecture"
OUT = DOCS / "diagrams/sequences"
# Diagrams for the end-to-end test issue: no page shows them, but they are drawn and exported the same way.
ISSUE_OUT = DOCS / "diagrams/e2e-issue"
TOOLS = Path(__file__).resolve().parent / "excalidraw"
# Pages outside docs/architecture that also show sequence diagrams.
EXTRA_PAGES = [ROOT / "docs/services/engagement-outreach/history/spec.md"]

_IMAGE = re.compile(r"!\[([^\]]*)\]\(([^)\s]*?/sequences/([a-z0-9][a-z0-9-]*)\.png)\)")
_SECTION_END = re.compile(r"^(#{1,3} |\[?!\[[^\]]*\]\([^)]*/sequences/)", re.M)
_SOURCE_COMMENT = re.compile(r"<!-- excalidraw-sha256: ([0-9a-f]{64}) -->")
_REFERENCE = re.compile(r"`([A-Za-z0-9_.\-/]+/[A-Za-z0-9_.\-]+\.[A-Za-z0-9]+)(?:#([^`]+))?`")
_IDENTIFIER = re.compile(r"[A-Za-z_][A-Za-z0-9_]*")
_CODE = {".java", ".kt", ".ts", ".tsx", ".js", ".py"}
# "<root or module directory under terraform/>/<type>.<name>", as in the diagram model.
_TERRAFORM_ADDRESS = re.compile(r"^(bootstrap|foundation|security|environments/[a-z0-9-]+|modules/[a-z0-9-]+)/"
                                r"(module\.[a-z0-9_]+|[a-z0-9_]+\.[a-z0-9_]+)$")


@dataclass
class Diagram:
    id: str
    page: Path
    alt: str
    link: str  # the PNG's path as written in the page
    end: int  # where the picture ends in the page's text

    @property
    def source(self) -> Path:
        return OUT / f"{self.id}.excalidraw"


def pages() -> list[Path]:
    architecture = sorted(path for path in DOCS.rglob("*.md") if "diagrams" not in path.parts)
    return architecture + EXTRA_PAGES


def diagrams() -> list[Diagram]:
    found = []
    for page in pages():
        for match in _IMAGE.finditer(page.read_text()):
            found.append(Diagram(match.group(3), page, match.group(1), match.group(2), match.end()))
    return found


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def recorded_in_svg(path: Path) -> str | None:
    match = _SOURCE_COMMENT.search(path.read_text())
    return match.group(1) if match else None


def recorded_in_png(path: Path) -> str | None:
    match = re.search(rb"excalidraw-sha256\0([0-9a-f]{64})", path.read_bytes())
    return match.group(1).decode() if match else None


def step_numbers(diagram_id: str) -> list[int]:
    """The numbered step badges drawn in the diagram's source: ellipses whose bound text is a whole number."""
    scene = json.loads((OUT / f"{diagram_id}.excalidraw").read_text())
    live = [element for element in scene["elements"] if not element.get("isDeleted")]
    badges = {element["id"] for element in live if element["type"] == "ellipse"}
    return [int(element["text"]) for element in live if element["type"] == "text"
            and element.get("containerId") in badges and element["text"].strip().isdigit()]


def step_count(diagram_id: str) -> int:
    return len(step_numbers(diagram_id))


def table_steps(diagram: Diagram) -> set[int] | None:
    """The step numbers in the first column of the table under the picture, or None when it has no table."""
    after = diagram.page.read_text()[diagram.end:]
    stop = _SECTION_END.search(after)
    rows = [line for line in (after[:stop.start()] if stop else after).splitlines() if line.lstrip().startswith("|")]
    numbers: set[int] = set()
    seen = False
    for row in rows:
        cell = row.strip().strip("|").split("|")[0].strip()
        if not cell or set(cell) <= set("-: ") or cell.lower() == "step":
            continue
        seen = True
        for start, end in re.findall(r"(\d+)(?:\s*[–-]\s*(\d+))?", cell):
            numbers |= set(range(int(start), int(end or start) + 1))
    return numbers if seen else None


def references(page: Path) -> list[tuple[str, str | None]]:
    """Backticked references in the page's table rows, outside the generated Terraform table (its addresses
    are checked by the diagram tests, which also know which belong to unmerged pull requests)."""
    found = []
    generated = False
    for line in page.read_text().splitlines():
        if line.strip() in ("<!-- terraform-table:start -->", "<!-- terraform-table:end -->"):
            generated = line.strip().endswith("start -->")
        elif line.lstrip().startswith("|") and not generated:
            found += [(path, symbol) for path, symbol in _REFERENCE.findall(line)]
    return [(path, symbol or None) for path, symbol in found]


def _declared(text: str, name: str, suffix: str) -> bool:
    word = re.escape(name)
    patterns = {
        ".java": [rf"\b(class|interface|enum|record|@interface)\s+{word}\b",
                  rf"^[ \t]*(?:@\w+(?:\([^)]*\))?\s+)*(?:(?:public|protected|private|static|final|abstract|default|"
                  rf"synchronized|native)\s+)*(?:<[^>]+>\s+)?[\w<>\[\],.? ]+\s+{word}\s*\(",
                  rf"^[ \t]*(?:(?:public|protected|private)\s+)?{word}\s*\(",  # constructor
                  rf"\b{word}\s*=", rf"^[ \t]*{word}\s*[,(;]", rf"^[ \t]*{word}\s*$"],  # constants, enum members
        ".py": [rf"^[ \t]*(?:async\s+)?def\s+{word}\b", rf"^[ \t]*class\s+{word}\b", rf"^[ \t]*{word}\s*[:=]"],
    }
    script = [rf"\b(function|class|interface|type|enum|const|let|var)\s+{word}\b",
              rf"^[ \t]*(?:export\s+)?(?:default\s+)?(?:async\s+)?(?:function\s*\*?\s*)?{word}\s*[(<]",
              rf"^[ \t]*(?:public|private|protected|static|async|readonly|\s)*{word}\s*[(:=]",
              rf"\b{word}\s*:\s*(?:async\s*)?\(", rf"\b{word}\s*=\s*(?:async\s*)?\("]
    for key in (".ts", ".tsx", ".js"):
        patterns[key] = script
    patterns[".kt"] = [rf"\b(class|interface|object|fun|val|var)\s+{word}\b"]
    return any(re.search(pattern, text, flags=re.M) for pattern in patterns[suffix])


def _shown(path: Path) -> str:
    return str(path.relative_to(ROOT)) if path.is_relative_to(ROOT) else str(path)


def _export_problems(source: Path, where: str) -> list[str]:
    """The SVG and PNG beside a source must exist and record the source's current SHA-256."""
    found = []
    digest = sha256(source)
    hint = "run python3 scripts/diagrams/sequences.py --render"
    for suffix, recorded in ((".svg", recorded_in_svg), (".png", recorded_in_png)):
        path = source.with_suffix(suffix)
        if not path.is_file():
            found.append(f"{where}: {path.name} is missing; {hint}")
        elif recorded(path) != digest:
            found.append(f"{where}: {path.name} was not exported from the current {source.name}; {hint}")
    return found


def _picture_problems(diagram: Diagram) -> list[str]:
    found = []
    where = f"{_shown(diagram.page)}: {diagram.id}"
    if (diagram.page.parent / diagram.link).resolve() != (OUT / f"{diagram.id}.png").resolve():
        found.append(f"{where}: the image path {diagram.link} does not lead to {_shown(OUT)}/{diagram.id}.png")
    if not diagram.alt.strip():
        found.append(f"{where}: the image has no alt text")
    if not diagram.source.is_file():
        return found + [f"{where}: no source {_shown(diagram.source)}"]
    try:
        numbers = step_numbers(diagram.id)
    except (ValueError, KeyError) as error:
        return found + [f"{where}: {diagram.source.name} is not an Excalidraw file ({error})"]
    if sorted(numbers) != list(range(1, len(numbers) + 1)):
        found.append(f"{where}: the steps drawn are not numbered 1 to {len(numbers)} once each: {sorted(numbers)}")
    found += _export_problems(diagram.source, where)
    if diagram.page.is_relative_to(DOCS):
        listed = table_steps(diagram)
        if listed is None:
            found.append(f"{where}: no table of steps and code under the picture")
        else:
            drawn = set(numbers)
            if drawn - listed:
                found.append(f"{where}: the table does not explain step {sorted(drawn - listed)}")
            if listed - drawn:
                found.append(f"{where}: the table names step {sorted(listed - drawn)}, which the picture does not have")
    return found


def problems() -> list[str]:
    found = []
    shown: dict[str, Path] = {}
    for diagram in diagrams():
        if diagram.id in shown:
            found.append(f"{diagram.page.relative_to(ROOT)}: diagram id {diagram.id} is also used in "
                         f"{shown[diagram.id].relative_to(ROOT)}")
        shown[diagram.id] = diagram.page
        found += _picture_problems(diagram)
    for stale in sorted(OUT.glob("*")):
        if stale.stem not in shown and stale.suffix in (".excalidraw", ".svg", ".png"):
            found.append(f"{stale.relative_to(ROOT)}: no page shows this diagram any more; delete it")
    sources = {path.stem for path in ISSUE_OUT.glob("*.excalidraw")}
    for source in sorted(ISSUE_OUT.glob("*.excalidraw")):
        found += _export_problems(source, _shown(source))
    for stale in sorted(ISSUE_OUT.glob("*")):
        if stale.suffix in (".svg", ".png") and stale.stem not in sources:
            found.append(f"{_shown(stale)}: no .excalidraw source beside it; delete it")
    for page in pages():
        if re.search(r"```mermaid\n\s*(%%[^\n]*\n\s*)*sequenceDiagram", page.read_text()):
            found.append(f"{page.relative_to(ROOT)}: still has a Mermaid sequence diagram; draw it in Excalidraw instead")
    for page in pages():
        if not page.is_relative_to(DOCS):
            continue  # the cited-code check is for the architecture pages
        for path, symbol in references(page):
            where = f"{page.relative_to(ROOT)}: `{path}{'#' + symbol if symbol else ''}`"
            target = ROOT / path
            if not target.is_file() and _TERRAFORM_ADDRESS.match(path) and symbol is None:
                if not reference_exists(path):
                    found.append(f"{where}: no such Terraform resource or module")
                continue
            if not target.is_file():
                found.append(f"{where}: no such file")
                continue
            if symbol is None:
                continue
            text = target.read_text(errors="replace")
            if target.suffix in _CODE and _IDENTIFIER.fullmatch(symbol):
                if not _declared(text, symbol, target.suffix):
                    found.append(f"{where}: {symbol} is not declared in that file")
            elif symbol not in text:
                found.append(f"{where}: {symbol!r} does not appear in that file")
    return found


def export(check: bool = False) -> int:
    """Run the Node exporter over every source: write the SVGs and PNGs, or with check=True only compare them."""
    if not (TOOLS / "node_modules").is_dir():
        subprocess.run(["npm", "ci", "--no-audit", "--no-fund"], cwd=TOOLS, check=True)
    codes = [subprocess.run(["node", "export.mjs", str(folder)] + (["--check"] if check else []), cwd=TOOLS).returncode
             for folder in (OUT, ISSUE_OUT)]
    return max(codes)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--render", action="store_true", help="export every SVG and PNG from its .excalidraw file")
    parser.add_argument("--check-render", action="store_true",
                        help="render each source again and fail when the committed SVG differs")
    arguments = parser.parse_args()
    if arguments.render and export() != 0:
        return 1
    found = problems()
    if found:
        print("\n".join(found), file=sys.stderr)
        return 1
    print(f"{len(diagrams())} sequence diagrams; every code reference exists and every picture is current")
    if arguments.check_render and export(check=True) != 0:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

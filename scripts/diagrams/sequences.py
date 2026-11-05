"""The sequence diagrams in docs/architecture: check their code references, and render them with mermaid-cli.

    python3 scripts/diagrams/sequences.py            # check only (also run by the unit tests)
    python3 scripts/diagrams/sequences.py --render   # plus SVG and PNG in docs/architecture/diagrams/sequences/

Each diagram is a fenced ``mermaid`` block whose first line is ``%% id: <id>``. Its code entry-point table
cites ``path/from/repo/root#symbol`` or a whole ``path``. The check fails when a path does not exist, or when
the symbol is not in that file; in Java, TypeScript and Python an identifier must be declared there (a class,
method, function, constant or enum member), not only mentioned. Rendering needs Node.js; it runs
``npx -y @mermaid-js/mermaid-cli``.
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from terraform_refs import reference_exists  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
DOCS = ROOT / "docs/architecture"
OUT = DOCS / "diagrams/sequences"
MERMAID_CLI = "@mermaid-js/mermaid-cli@12.2.0"

_BLOCK = re.compile(r"```mermaid\n(.*?)```", re.S)
_ID = re.compile(r"^%% id: ([a-z0-9][a-z0-9-]*)\s*$", re.M)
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
    source: str


def pages() -> list[Path]:
    return sorted(path for path in DOCS.rglob("*.md") if "diagrams" not in path.parts)


def diagrams() -> list[Diagram]:
    found = []
    for page in pages():
        for block in _BLOCK.findall(page.read_text()):
            match = _ID.search(block)
            if match:
                found.append(Diagram(match.group(1), page, block))
    return found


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


def problems() -> list[str]:
    found = []
    ids: dict[str, Path] = {}
    for diagram in diagrams():
        if diagram.id in ids:
            found.append(f"{diagram.page.relative_to(ROOT)}: diagram id {diagram.id} is also used in "
                         f"{ids[diagram.id].relative_to(ROOT)}")
        ids[diagram.id] = diagram.page
        if not re.search(r"^\s*sequenceDiagram\s*$", diagram.source, flags=re.M):
            found.append(f"{diagram.id}: not a sequenceDiagram")
        if not re.search(r"^\s*autonumber(\s+\d+)?\s*$", diagram.source, flags=re.M):
            found.append(f"{diagram.id}: steps are not numbered (autonumber)")
    for page in pages():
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


def render(diagram: Diagram, out: Path = OUT) -> None:
    out.mkdir(parents=True, exist_ok=True)
    # The default theme: "neutral" draws notes white on grey and hides text that overflows them.
    config = '{"theme": "default", "sequence": {"showSequenceNumbers": true}}'
    with tempfile.TemporaryDirectory() as scratch:
        source = Path(scratch) / f"{diagram.id}.mmd"
        source.write_text(diagram.source)
        settings = Path(scratch) / "config.json"
        settings.write_text(config)
        for suffix, extra in ((".svg", []), (".png", ["--scale", "2"])):
            subprocess.run(["npx", "-y", MERMAID_CLI, "--input", str(source), "--output",
                            str(out / f"{diagram.id}{suffix}"), "--configFile", str(settings),
                            "--backgroundColor", "white", *extra], check=True, capture_output=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--render", action="store_true", help="render each diagram to SVG and PNG")
    arguments = parser.parse_args()
    found = problems()
    if found:
        print("\n".join(found), file=sys.stderr)
        return 1
    every = diagrams()
    print(f"{len(every)} sequence diagrams; every code reference exists")
    if arguments.render:
        for diagram in every:
            render(diagram)
            print(f"rendered {diagram.id}")
        known = {diagram.id for diagram in every}
        for stale in sorted(OUT.glob("*")):
            if stale.stem not in known:
                print(f"no longer in the docs, remove it: {stale.relative_to(ROOT)}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())

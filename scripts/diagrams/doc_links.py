"""Check relative links and images in Markdown: the file must exist, and a #heading must exist in it.

    python3 scripts/diagrams/doc_links.py                     # the architecture pages and docs/README.md
    python3 scripts/diagrams/doc_links.py docs README.md      # any files or folders

Web links (http, https, mailto) are not fetched. Anchors follow GitHub's heading ids: lower case, punctuation
removed, spaces turned into hyphens, and -1, -2 added to repeats.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEFAULT = [ROOT / "docs/architecture", ROOT / "docs/README.md"]

_LINK = re.compile(r"!?\[(?:[^\]\[]|\[[^\]]*\])*\]\(([^)\s]+)(?:\s+\"[^\"]*\")?\)")
_FENCE = re.compile(r"^```.*?^```", re.S | re.M)
_INLINE_CODE = re.compile(r"`[^`\n]*`")


def anchors(page: Path) -> set[str]:
    found: set[str] = set()
    counts: dict[str, int] = {}
    text = _FENCE.sub("", page.read_text())
    for heading in re.findall(r"^#{1,6}\s+(.+?)\s*#*\s*$", text, flags=re.M):
        heading = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", heading)
        slug = re.sub(r"[^\w\- ]", "", heading.strip().lower().replace("`", "")).replace(" ", "-")
        number = counts.get(slug, 0)
        counts[slug] = number + 1
        found.add(slug if number == 0 else f"{slug}-{number}")
    return found


def links(page: Path) -> list[str]:
    text = _INLINE_CODE.sub("", _FENCE.sub("", page.read_text()))
    return _LINK.findall(text)


def problems(targets: list[Path] | None = None) -> list[str]:
    files: list[Path] = []
    for target in targets or DEFAULT:
        files += sorted(target.rglob("*.md")) if target.is_dir() else [target]
    found = []
    for page in files:
        for link in links(page):
            if re.match(r"^[a-z][a-z0-9+.-]*:", link):
                continue
            path, _, anchor = link.partition("#")
            target = (page.parent / path).resolve() if path else page
            where = f"{page.relative_to(ROOT)}: ({link})"
            if not target.exists():
                found.append(f"{where}: no such file")
            elif anchor and target.suffix == ".md" and anchor not in anchors(target):
                found.append(f"{where}: no heading #{anchor}")
    return found


def main() -> int:
    targets = [Path(argument).resolve() for argument in sys.argv[1:]] or None
    found = problems(targets)
    print("\n".join(found) if found else "every relative link and image resolves", file=sys.stderr if found else sys.stdout)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())

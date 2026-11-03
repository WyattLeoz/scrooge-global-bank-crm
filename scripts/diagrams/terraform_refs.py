"""Checks that every element of a diagram model still exists in Terraform (or in the repository).

A reference is one of:
- ``<dir>/<type>.<name>``: a ``resource "<type>" "<name>"`` block in ``terraform/<dir>/*.tf``
  (``<dir>`` is a root such as ``environments/dev`` or a module such as ``modules/aurora``);
- ``<dir>/module.<name>``: a ``module "<name>"`` block there;
- ``file:<path>``: a file in the repository, for things Terraform does not build (CI workflows).

An element with no reference must say why in ``external`` (a Google API, a person, a GitHub job).
"""
from __future__ import annotations

import re
from functools import lru_cache
from pathlib import Path

from diagram import Badge, Model, Point, Text

ROOT = Path(__file__).resolve().parents[2]
TERRAFORM = ROOT / "terraform"

_BLOCK = re.compile(r'^\s*(resource|module)\s+"([^"]+)"(?:\s+"([^"]+)")?', re.MULTILINE)


@lru_cache(maxsize=None)
def declared(directory: str) -> frozenset[str]:
    """Every resource and module address declared directly in terraform/<directory>."""
    found = set()
    for path in sorted((TERRAFORM / directory).glob("*.tf")):
        for kind, first, second in _BLOCK.findall(path.read_text()):
            found.add(f"module.{first}" if kind == "module" else f"{first}.{second}")
    return frozenset(found)


def reference_exists(reference: str) -> bool:
    if reference.startswith("file:"):
        return (ROOT / reference.removeprefix("file:")).exists()
    directory, _, address = reference.rpartition("/")
    if not directory or not (TERRAFORM / directory).is_dir():
        return False
    return address in declared(directory)


def problems(model: Model) -> list[str]:
    """What is wrong with the model's references, one line each; empty when every element checks out."""
    found = []
    for item in model.items:
        if isinstance(item, (Text, Badge, Point)):
            continue
        if not item.tf and not item.external:
            found.append(f"{item.id}: names no Terraform resource and is not marked external")
        for reference in item.tf:
            if not reference_exists(reference):
                found.append(f"{item.id}: {reference} is not in the repository")
    return found

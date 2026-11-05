"""The architecture model the diagrams are drawn from, and how it is written as a draw.io file.

Every element is placed in absolute page coordinates. The writer nests each element inside its parent
group (so the file stays editable: moving the VPC moves what is in it) by converting to coordinates
relative to that parent, as draw.io expects.

Three flags keep the diagrams honest about what is built:
- ``gate``: the element exists only when a Terraform switch is on. The model keeps the switch (the
  Terraform table in solution-view.md and the tests use it), but the drawing shows the part as built in the
  dev environment: a gate frame is not drawn, what is inside it is drawn as an ordinary part, and arrows
  to it are drawn as ordinary arrows.
- ``planned_in_pr``: the element comes with a pull request that is not merged yet. It is left out of the
  drawing (and out of the Terraform-reference check) until that PR's key is in ``merged``.
- ``removed_in_pr`` / ``gate_removed_in_pr``: the PR removes the element, or turns its switch into the
  default, so once merged the element disappears or is drawn solid.
"""
from __future__ import annotations

from dataclasses import dataclass, field, replace
from html import escape
from typing import Iterable
from xml.etree import ElementTree as ET

from style import EDGE_STYLES, GROUP_STYLES, icon_style, label_style


@dataclass
class Item:
    id: str
    label: str = ""
    parent: str | None = None
    x: float = 0
    y: float = 0
    w: float = 44
    h: float = 44
    # Terraform addresses, "<root or module dir under terraform/>/<type>.<name>", "file:<repo path>",
    # or empty when ``external`` explains why there is nothing to point at.
    tf: tuple[str, ...] = ()
    external: str | None = None
    gate: str | None = None
    planned_in_pr: str | None = None
    removed_in_pr: str | None = None
    gate_removed_in_pr: str | None = None
    # Label to use once a PR is merged, for elements a PR changes rather than adds.
    label_after: dict[str, str] = field(default_factory=dict)
    feature: tuple[str, ...] = ()


@dataclass
class Group(Item):
    kind: str = "panel"
    style_extra: str = ""


@dataclass
class Node(Item):
    icon: str = "fargate"
    label_at: str = "bottom"
    font_size: int = 11
    style_extra: str = ""


@dataclass
class Text(Item):
    font_size: int = 10
    align: str = "left"
    style_extra: str = ""
    tf: tuple[str, ...] = ()
    external: str | None = "annotation"


@dataclass
class Badge(Item):
    w: float = 28
    h: float = 28
    external: str | None = "annotation"


@dataclass
class Point(Item):
    """An invisible anchor, for the legend's sample arrows."""
    w: float = 1
    h: float = 1
    external: str | None = "annotation"


@dataclass
class Edge:
    id: str
    source: str
    target: str
    kind: str = "sync"
    label: str = ""
    points: tuple[tuple[float, float], ...] = ()
    exit: tuple[float, float] | None = None
    entry: tuple[float, float] | None = None
    label_pos: float | None = None
    gate: str | None = None
    planned_in_pr: str | None = None
    removed_in_pr: str | None = None
    feature: tuple[str, ...] = ()
    style_extra: str = ""


@dataclass
class Model:
    title: str
    items: list[Item]
    edges: list[Edge]
    width: int = 2400
    height: int = 1700
    # Ids drawn in the planned style by resolve(show_planned=True).
    planned_preview: set[str] = field(default_factory=set)

    def by_id(self) -> dict[str, Item]:
        return {item.id: item for item in self.items}


def resolve(model: Model, merged: Iterable[str] = (), show_planned: bool = False) -> Model:
    """The model as built once the PRs in ``merged`` are merged.

    Planned elements of unmerged PRs are dropped, unless ``show_planned`` draws them as a preview in the
    planned style (never as built)."""
    merged = set(merged)
    items: list[Item] = []
    planned_ids: set[str] = set()
    for item in model.items:
        if item.removed_in_pr in merged:
            continue
        if item.planned_in_pr and item.planned_in_pr not in merged:
            if not show_planned:
                continue
            planned_ids.add(item.id)
        changes = {}
        if item.gate_removed_in_pr in merged:
            changes["gate"] = None
        for pr, label in item.label_after.items():
            if pr in merged:
                changes["label"] = label
        items.append(replace(item, **changes) if changes else item)
    kept = {item.id for item in items}
    # Children of a dropped group go with it.
    changed = True
    while changed:
        changed = False
        for item in list(items):
            if item.parent and item.parent not in kept:
                items.remove(item)
                kept.discard(item.id)
                changed = True
    edges = []
    for edge in model.edges:
        if edge.removed_in_pr in merged:
            continue
        if edge.planned_in_pr and edge.planned_in_pr not in merged and not show_planned:
            continue
        if edge.source in kept and edge.target in kept:
            edges.append(edge)
    preview = planned_ids | {edge.id for edge in edges if edge.planned_in_pr and edge.planned_in_pr not in merged}
    return Model(model.title, items, edges, model.width, model.height, preview)


def effective_gate(item: Item, by_id: dict[str, Item]) -> str | None:
    """The switch an item depends on: its own, or the nearest gated ancestor's."""
    current: Item | None = item
    while current is not None:
        if current.gate:
            return current.gate
        current = by_id.get(current.parent) if current.parent else None
    return None


def _drawn_parent(item: Item, by_id: dict[str, Item]) -> Item | None:
    """The nearest ancestor that is drawn: a gate frame is left out, so its contents sit in its parent."""
    parent = by_id.get(item.parent) if item.parent else None
    while isinstance(parent, Group) and parent.kind == "gate":
        parent = by_id.get(parent.parent) if parent.parent else None
    return parent


def _absolute_origin(item: Item, by_id: dict[str, Item]) -> tuple[float, float]:
    parent = _drawn_parent(item, by_id)
    return (parent.x, parent.y) if parent else (0.0, 0.0)


def to_drawio(model: Model, page_name: str = "Solution view", highlight: set[str] | None = None) -> str:
    """Write the model as a draw.io document. ``highlight``, if given, greys out everything not in it."""
    by_id = model.by_id()
    planned = model.planned_preview
    mxfile = ET.Element("mxfile", host="scripts/diagrams")
    diagram = ET.SubElement(mxfile, "diagram", id=page_name.lower().replace(" ", "-"), name=page_name)
    graph = ET.SubElement(diagram, "mxGraphModel", grid="0", page="1", gridSize="10", guides="1",
                          tooltips="1", connect="1", arrows="1", fold="1", pageScale="1",
                          pageWidth=str(model.width), pageHeight=str(model.height), math="0", shadow="0")
    root = ET.SubElement(graph, "root")
    ET.SubElement(root, "mxCell", id="0")
    ET.SubElement(root, "mxCell", id="1", parent="0")

    def dim(item_id: str) -> bool:
        return highlight is not None and item_id not in highlight

    for item in model.items:
        if isinstance(item, Group) and item.kind == "gate":
            continue
        gate = effective_gate(item, by_id)
        style = _item_style(item, gate)
        if item.id in planned:
            style += "opacity=60;dashed=1;dashPattern=2 3;strokeColor=#7D8998;"
        if dim(item.id) and not isinstance(item, Group):
            style += "opacity=20;textOpacity=25;"
        label = _item_label(item, gate)
        if item.id in planned:
            label += f"<br><i>planned · {escape(item.planned_in_pr or '')}</i>"
        ox, oy = _absolute_origin(item, by_id)
        parent = _drawn_parent(item, by_id)
        cell = ET.SubElement(root, "mxCell", id=item.id, parent=parent.id if parent else "1", style=style,
                             value=label, vertex="1")
        ET.SubElement(cell, "mxGeometry", x=_n(item.x - ox), y=_n(item.y - oy), width=_n(item.w),
                      height=_n(item.h), **{"as": "geometry"})

    for edge in model.edges:
        style = EDGE_STYLES[edge.kind] + edge.style_extra
        if edge.exit:
            style += f"exitX={edge.exit[0]};exitY={edge.exit[1]};exitDx=0;exitDy=0;"
        if edge.entry:
            style += f"entryX={edge.entry[0]};entryY={edge.entry[1]};entryDx=0;entryDy=0;"
        if edge.id in planned:
            style += "opacity=60;dashed=1;dashPattern=2 3;strokeColor=#7D8998;"
        if highlight is not None and edge.id not in highlight:
            style += "opacity=15;textOpacity=20;"
        cell = ET.SubElement(root, "mxCell", id=edge.id, parent="1", style=style, value=edge.label,
                             edge="1", source=edge.source, target=edge.target)
        geometry = ET.SubElement(cell, "mxGeometry", relative="1", **{"as": "geometry"})
        if edge.label_pos is not None:
            geometry.set("x", str(edge.label_pos))
        if edge.points:
            array = ET.SubElement(geometry, "Array", **{"as": "points"})
            for px, py in edge.points:
                ET.SubElement(array, "mxPoint", x=_n(px), y=_n(py))
    ET.indent(mxfile)
    return ET.tostring(mxfile, encoding="unicode") + "\n"


def _n(value: float) -> str:
    return str(int(value)) if float(value).is_integer() else f"{value:.2f}"


def _item_label(item: Item, gate: str | None) -> str:
    if isinstance(item, Group) and item.kind == "gate":
        return item.label or f"switch: {gate}"
    return item.label


def _item_style(item: Item, gate: str | None) -> str:
    if isinstance(item, Group):
        return GROUP_STYLES[item.kind] + item.style_extra
    if isinstance(item, Badge):
        return GROUP_STYLES["badge"]
    if isinstance(item, Point):
        return "point;html=1;"
    if isinstance(item, Text):
        return label_style(item.font_size, item.align) + item.style_extra
    assert isinstance(item, Node)
    return icon_style(item.icon, item.label_at, item.font_size) + item.style_extra


def overlapping_nodes(model: Model) -> list[tuple[str, str]]:
    """Pairs of icons whose boxes overlap (labels are checked by eye on the PNG)."""
    nodes = [item for item in model.items if isinstance(item, (Node, Badge))]
    pairs = []
    for index, first in enumerate(nodes):
        for second in nodes[index + 1:]:
            if (first.x < second.x + second.w and second.x < first.x + first.w
                    and first.y < second.y + second.h and second.y < first.y + first.h):
                pairs.append((first.id, second.id))
    return pairs


def outside_parent(model: Model) -> list[str]:
    """Items not drawn fully inside their parent group."""
    by_id = model.by_id()
    wrong = []
    for item in model.items:
        parent = by_id.get(item.parent) if item.parent else None
        if parent and not (parent.x <= item.x and item.x + item.w <= parent.x + parent.w
                           and parent.y <= item.y and item.y + item.h <= parent.y + parent.h):
            wrong.append(item.id)
    return wrong

"""Shared helpers for the detail views D1–D9: small pages meant to be read on A4 landscape.

A view reuses D0's elements by id (``Canvas.use``), keeping their Terraform references, switch and planned/
removed flags, and only moves them and shortens their labels. Elements D0 does not show (security groups,
pipeline jobs, backup copies) are added with ``Canvas.new`` and checked against Terraform like any other.
Numbers on the arrows are the steps of the feature's main sequence diagram, listed in the steps panel.
"""
from __future__ import annotations

import re
from dataclasses import replace

from diagram import Edge, Group, Model, Node, Point, Text

FONT = 13
EDGE_FONT = "fontSize=13;"


class Canvas:
    def __init__(self, name: str, title: str, subtitle: str, width: int, height: int):
        self.name, self.title = name, title
        self.width, self.height = width, height
        self.items: list = []
        self.edges: list[Edge] = []
        self._catalog = None
        # view id → D0 id, for the elements reused from D0
        self.reused: dict[str, str] = {}
        self.text("title", f"<b>{title}</b>", 0, 0, width - 20, 32, font=22)
        self.text("subtitle", subtitle, 2, 34, width - 20, 22, font=14)

    def catalog(self) -> dict:
        if self._catalog is None:
            import solution_model

            self._catalog = solution_model.build().by_id()
        return self._catalog

    def use(self, id: str, x: float, y: float, parent: str | None, label: str | None = None, at: str = "bottom",
            size: float = 48, new_id: str | None = None):
        """Place D0's element ``id`` here; ``new_id`` when a view shows it twice."""
        base = self.catalog()[id]
        assert isinstance(base, Node), f"{id} is not an icon in D0"
        node = replace(base, id=new_id or id, x=x, y=y, w=size, h=size, parent=parent, label_at=at,
                       font_size=FONT, label=base.label if label is None else label, feature=(self.name,),
                       # A label written for this view wins over D0's relabelling after a merge.
                       label_after=base.label_after if label is None else {})
        self.reused[node.id] = id
        self.items.append(node)
        return node

    def new(self, id: str, label: str, icon: str, x: float, y: float, parent: str | None, tf=(), external=None,
            at: str = "bottom", size: float = 48, **extra):
        node = Node(id=id, label=label, icon=icon, x=x, y=y, w=size, h=size, parent=parent, label_at=at,
                    tf=tuple(tf), external=external, font_size=FONT, feature=(self.name,), **extra)
        self.items.append(node)
        return node

    def frame(self, id: str, label: str, kind: str, x, y, w, h, parent=None, tf=(), external="frame", **extra):
        group = Group(id=id, label=label, kind=kind, x=x, y=y, w=w, h=h, parent=parent, tf=tuple(tf),
                      external=external if not tf else None, **extra)
        self.items.append(group)
        return group

    def gate(self, id: str, switch: str, x, y, w, h, parent=None, label: str | None = None, **extra):
        return self.frame(id, label or switch, "gate", x, y, w, h, parent=parent, gate=switch,
                          style_extra="fontSize=12;", **extra)

    def text(self, id: str, label: str, x, y, w, h, font: int = FONT, align: str = "left", parent=None, **extra):
        item = Text(id=id, label=label, x=x, y=y, w=w, h=h, font_size=font, align=align, parent=parent, **extra)
        self.items.append(item)
        return item

    def edge(self, source: str, target: str, label: str = "", kind: str = "sync", exit=None, entry=None,
             points=(), label_pos=None, **extra):
        edge = Edge(f"{self.name}:{source}>{target}:{len(self.edges)}", source, target, kind=kind, label=label,
                    exit=exit, entry=entry, points=tuple(points), label_pos=label_pos, style_extra=EDGE_FONT,
                    feature=(self.name,), **extra)
        self.edges.append(edge)
        return edge

    def steps(self, x, y, w, sequence: str, page: str, lines: list[str], notes: str = "",
              then: tuple[tuple[str, list[str]], ...] = (), cuts: tuple[int, ...] = ()):
        """The numbered steps of the main sequence diagram, plus notes.

        A main flow too long for one diagram continues in ``then``: more (sequence id, steps) pairs, numbered on
        from the first, each a further part of the same flow on the same page. Or ``sequence`` is a tuple of
        ids and ``cuts`` the step counts after which each part ends."""
        if isinstance(sequence, tuple):
            bounds = [0, *cuts, len(lines)]
            parts = tuple((name, lines[bounds[i]:bounds[i + 1]]) for i, name in enumerate(sequence))
            sequence = sequence[0]
        else:
            parts = ((sequence, lines),) + tuple(then)
        lines = [line for _, part in parts for line in part]
        self.sequence, self.sequences, self.page, self.step_count = sequence, [s for s, _ in parts], page, len(lines)
        body = "<br>".join(f"<b>{index}</b>&nbsp; {line}" for index, line in enumerate(lines, 1))
        line, list_top = 17, y + 50
        list_height = line * len(lines) + 6
        notes_height = 0
        if notes:
            per_line = int((w - 20) / 6.6)
            parts = re.split(r"<br>", notes)
            notes_height = 17 * sum(max(1, -(-len(re.sub(r"<[^>]+>", "", part)) // per_line)) for part in parts) + 8
        height = list_top - y + list_height + (notes_height + 10 if notes else 0) + 8
        self.frame("steps", "Main flow", "panel", x, y, w, height,
                   style_extra="fontSize=15;align=left;spacingLeft=10;")
        italic = [f"<i>{name}</i>" for name in self.sequences]
        names = italic[0] if len(italic) == 1 else ", ".join(italic[:-1]) + " and " + italic[-1]
        self.text("steps_source", f"Steps of {names}" + (f" on {page}" if len(self.sequences) == 1 else ""), x + 10, y + 26, w - 20, 20,
                  font=12, parent="steps")
        self.text("steps_list", body, x + 10, list_top, w - 20, list_height, font=14, parent="steps")
        if notes:
            self.text("steps_notes", notes, x + 10, list_top + list_height + 6, w - 20, notes_height, font=13,
                      parent="steps")
        self.steps_bottom = y + height

    def legend(self, x, y, w=420, planned: bool = False, rows=None):
        rows = rows or [("sync", "request (sync)"), ("async", "message or event"), ("db", "database access")]
        height = 34 + 24 * len(rows) + (24 if planned else 0)
        self.frame("legend", "", "panel", x, y, w, height, style_extra="fillColor=#FFFFFF;")
        top = y + 12
        for index, (kind, label) in enumerate(rows):
            row = top + 24 * index
            column = x + 14
            self.items += [Point(id=f"legend_{kind}_a", x=column, y=row + 9, parent="legend"),
                           Point(id=f"legend_{kind}_b", x=column + 54, y=row + 9, parent="legend")]
            self.text(f"legend_{kind}", label, column + 64, row, 200, 20, font=13, parent="legend")
            self.edges.append(Edge(f"legend_{kind}", f"legend_{kind}_a", f"legend_{kind}_b", kind=kind))
        row = top + 24 * len(rows) + 4
        if planned:
            self.text("legend_planned", "<i>planned · aws-resilience</i>: comes with an open pull request",
                      x + 14, row, w - 24, 20, font=13, parent="legend")

    def model(self) -> Model:
        return Model(self.title, self.items, self.edges, self.width, self.height)

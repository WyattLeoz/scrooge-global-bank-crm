// Lays a flow diagram out as Excalidraw elements: boxes on a grid joined by labelled arrows, one colour per kind of box.
// Used to start a diagram from an outline; the .excalidraw file is the source after that.
//
// outline = { title, caption?, nodes: [{ id, label, col, row, colour?, store?, wide? }], edges: [{ from, to, label?, dashed? }] }
//   col and row place a box on the grid (they may be fractions); colour is an index into PALETTE, or a
//   { stroke, ink, fill } object; store draws a dashed box (a place data is kept); emphasis draws a heavy border.
//   outline.bow is how far apart, in pixels, edges between the same two boxes bow (default 70).
//   outline.cell = [width, height] of a grid cell and outline.box the width of a box (default 300 x 190 and 214).
//   Several edges between the same two boxes are drawn side by side.
import { measure } from "./text.mjs";
import { createScene, SIZE, LINE, PALETTE, INK } from "./scene.mjs";

const LEFT = 60;

export function buildFlow(outline) {
  const { add, nextId, textLines, freeText, boxed, finish } = createScene();
  const [CELL_W, CELL_H] = outline.cell ?? [300, 190];
  const BOX_W = outline.box ?? 214;
  const titleHeight = outline.title ? SIZE.title * LINE + 34 : 0;
  const top = 30 + titleHeight;
  const colour = (spec) => (typeof spec === "object" ? [spec.stroke, spec.ink, spec.fill] : PALETTE[spec ?? 7]);

  const nodes = new Map(outline.nodes.map((node) => {
    const lines = textLines(node.label, SIZE.actor, (node.wide ? BOX_W + 40 : BOX_W) - 36);
    const width = node.wide ? BOX_W + 40 : BOX_W;
    const height = lines.length * SIZE.actor * LINE + 30;
    const cx = LEFT + CELL_W * (node.col + 0.5);
    const cy = top + 20 + CELL_H * (node.row + 0.5);
    return [node.id, { ...node, lines, width, height, cx, cy, colours: colour(node.colour) }];
  }));
  const width = LEFT * 2 + CELL_W * (Math.max(...outline.nodes.map((n) => n.col)) + 1);
  if (outline.title) freeText(outline.title, width / 2, 22, SIZE.title, INK, "center");
  let bottom = Math.max(...[...nodes.values()].map((n) => n.cy + n.height / 2));

  // Where the line from a box's centre towards a point leaves the box.
  const edgePoint = (node, towardX, towardY, gap = 6) => {
    const dx = towardX - node.cx;
    const dy = towardY - node.cy;
    const scale = 1 / Math.max(Math.abs(dx) / (node.width / 2 + gap), Math.abs(dy) / (node.height / 2 + gap));
    return [node.cx + dx * scale, node.cy + dy * scale];
  };

  // Edges between the same pair share the space, so they are offset across the line.
  const pairs = new Map();
  outline.edges.forEach((edge) => {
    const key = [edge.from, edge.to].sort().join("|");
    pairs.set(key, [...(pairs.get(key) ?? []), edge]);
  });

  const boxes = [...nodes.values()].map((node) => {
    const [stroke, ink, fill] = node.colours;
    return () => boxed(node.lines, SIZE.actor, ink, node.cx - node.width / 2, node.cy - node.height / 2, node.width, node.height,
      { strokeColor: stroke, backgroundColor: fill, strokeWidth: node.emphasis ? 4 : 2, strokeStyle: node.store ? "dashed" : "solid" });
  });
  const arrows = [];
  for (const edge of outline.edges) {
    const a = nodes.get(edge.from);
    const b = nodes.get(edge.to);
    const sharing = pairs.get([edge.from, edge.to].sort().join("|"));
    // Edges between the same pair bow apart; the sign follows the direction so two opposite edges do not swap sides.
    const bow = (sharing.indexOf(edge) - (sharing.length - 1) / 2) * (outline.bow ?? 70) * (edge.from < edge.to ? 1 : -1);
    const start = edgePoint(a, b.cx, b.cy);
    const end = edgePoint(b, a.cx, a.cy, 8);
    const length = Math.hypot(end[0] - start[0], end[1] - start[1]);
    const nx = -(end[1] - start[1]) / length;
    const ny = (end[0] - start[0]) / length;
    const mx = (start[0] + end[0]) / 2;
    const my = (start[1] + end[1]) / 2;
    const [stroke, ink] = a.colours;
    const points = bow
      ? [[0, 0], [mx + nx * bow - start[0], my + ny * bow - start[1]], [end[0] - start[0], end[1] - start[1]]]
      : [[0, 0], [end[0] - start[0], end[1] - start[1]]];
    arrows.push(() => {
      add("arrow", nextId("arrow"), { x: start[0], y: start[1], width: Math.abs(end[0] - start[0]), height: Math.abs(end[1] - start[1]),
        points, strokeColor: stroke, strokeStyle: edge.dashed ? "dashed" : "solid", startArrowhead: null, endArrowhead: "triangle",
        startBinding: null, endBinding: null, elbowed: false, lastCommittedPoint: null, roundness: bow ? { type: 2 } : null });
      if (!edge.label) return;
      const size = SIZE.label - 1;
      const lines = textLines(edge.label, size, 190);
      const h = lines.length * size * LINE;
      const w = Math.max(...lines.map((line) => measure(line, size)));
      // The label sits on the line (a bowed edge passes through its middle point), on a white patch that hides the line.
      const cx = mx + nx * bow;
      const cy = my + ny * bow;
      add("rectangle", nextId("patch"), { x: cx - w / 2 - 8, y: cy - h / 2 - 4, width: w + 16, height: h + 8, backgroundColor: "#ffffff",
        strokeColor: "transparent", strokeWidth: 0, roughness: 0, roundness: null });
      freeText(edge.label, cx, cy - h / 2, size, ink, "center", 190);
    });
  }
  arrows.forEach((draw) => draw());
  boxes.forEach((draw) => draw());

  if (outline.caption) {
    const lines = textLines(outline.caption, SIZE.note, width - 2 * LEFT);
    freeText(lines.join("\n"), LEFT, bottom + 56, SIZE.note, "#495057", "left");
    bottom += 56 + lines.length * SIZE.note * LINE;
  }
  return { scene: finish(), width, height: bottom + 50 };
}

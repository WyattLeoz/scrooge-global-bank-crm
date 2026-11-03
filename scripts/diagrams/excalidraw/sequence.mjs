// Lays a sequence diagram out as Excalidraw elements: one colour per actor, numbered steps, branches drawn as
// tinted bands. Used to start a diagram from an outline; the .excalidraw file is the source after that.
//
// outline = { title, actors: [{ id, label, group? }], items: [...] } where an item is one of
//   { msg: [from, to, text], dashed?, open? }            a numbered step; dashed = reply, open = asynchronous
//   { note: [actor, ...] | { left: actor } | { right: actor }, text }
//   { frame: "alt"|"opt"|"loop"|"par", branches: [{ label, items: [...] }] }
//   { group: "label" } on an actor draws a backdrop behind the actors that share it
import { generateNKeysBetween } from "fractional-indexing";
import { measure, WRAP } from "./text.mjs";

const FONT = 5; // Excalifont
const LINE = 1.25;
export const SIZE = { label: 19, note: 17, actor: 19, tag: 17, step: 15, title: 28 };

// stroke, dark text, light fill. One per actor, in the order they appear.
export const PALETTE = [
  ["#1971c2", "#1864ab", "#d0ebff"], ["#9c36b5", "#862e9c", "#f3d9fa"], ["#0c8599", "#0b7285", "#c5f6fa"],
  ["#e8590c", "#c2410c", "#ffe8cc"], ["#2f9e44", "#2b8a3e", "#d3f9d8"], ["#c2255c", "#a61e4d", "#ffdeeb"],
  ["#3b5bdb", "#364fc7", "#dbe4ff"], ["#495057", "#343a40", "#e9ecef"], ["#5c940d", "#4a7c0b", "#e9fac8"],
];
const NOTE = { fill: "#fff3bf", stroke: "#d4a017", text: "#4a3b00" };
const TINTS = { alt: ["#e7f5ff", "#fff0f6", "#ebfbee", "#f3f0ff"], opt: ["#ebfbee"], loop: ["#f3f0ff"], par: ["#e6fcf5", "#fff4e6"] };
const INK = "#1e1e1e";

function hash(text) {
  let h = 2166136261;
  for (const ch of text) h = Math.imul(h ^ ch.codePointAt(0), 16777619);
  return (h >>> 0) % 2000000000 + 1;
}

export function buildScene(outline) {
  const elements = [];
  let counter = 0;
  const add = (type, id, props) => {
    const element = {
      id, type, x: 0, y: 0, width: 0, height: 0, angle: 0, strokeColor: INK, backgroundColor: "transparent",
      fillStyle: "solid", strokeWidth: 2, strokeStyle: "solid", roughness: 1, opacity: 100, groupIds: [],
      frameId: null, index: null, roundness: null, seed: hash(id), version: 1, versionNonce: hash(id + "n"),
      isDeleted: false, boundElements: null, updated: 1, link: null, locked: false, ...props,
    };
    elements.push(element);
    return element;
  };
  const nextId = (kind) => `${kind}-${++counter}`;

  const textLines = (text, size, width) => {
    const lines = [];
    for (const paragraph of text.split("\n")) lines.push(...WRAP(paragraph, size, width));
    return lines;
  };
  const textProps = (lines, size, color, align, extra = {}) => {
    const text = lines.join("\n");
    const width = Math.max(...lines.map((line) => measure(line, size)));
    return { text, originalText: text, fontSize: size, fontFamily: FONT, textAlign: align, verticalAlign: "top",
      containerId: null, lineHeight: LINE, autoResize: true, strokeColor: color, width, height: lines.length * size * LINE, ...extra };
  };
  // Free text: x is the left edge, or the centre when align is "center".
  const freeText = (text, x, y, size, color, align = "left", maxWidth = 1e9, extra = {}) => {
    const lines = textLines(text, size, maxWidth);
    const props = textProps(lines, size, color, align, extra);
    const left = align === "center" ? x - props.width / 2 : align === "right" ? x - props.width : x;
    return add("text", nextId("text"), { ...props, x: left, y });
  };
  // A shape with its text bound inside it, so editing and moving them stays together.
  const boxed = (lines, size, color, x, y, width, height, shape) => {
    const id = nextId("box");
    const box = add("rectangle", id, { x, y, width, height, roundness: { type: 3 }, ...shape });
    const props = textProps(lines, size, color, "center");
    const text = add("text", nextId("text"), { ...props, x: x + (width - props.width) / 2, y: y + (height - props.height) / 2,
      verticalAlign: "middle", containerId: id, width: props.width });
    box.boundElements = [{ type: "text", id: text.id }];
    return box;
  };

  const actors = outline.actors.map((actor, index) => ({ ...actor, colour: PALETTE[index % PALETTE.length] }));
  const byId = Object.fromEntries(actors.map((actor) => [actor.id, actor]));
  const count = actors.length;
  const colW = count <= 4 ? 300 : count === 5 ? 270 : count === 6 ? 245 : count === 7 ? 225 : 205;
  const left = 50;
  const x = (id) => left + colW * (actors.findIndex((actor) => actor.id === id) + 0.5);
  const width = left * 2 + colW * count;

  // Header
  const title = outline.title ? freeText(outline.title, width / 2, 22, SIZE.title, INK, "center") : null;
  const grouped = actors.some((actor) => actor.group);
  const headerTop = (title ? 22 + SIZE.title * LINE + 26 : 30) + (grouped ? 30 : 0);
  const labelLines = actors.map((actor) => textLines(actor.label, SIZE.actor, colW - 52));
  const headerHeight = Math.max(...labelLines.map((lines) => lines.length)) * SIZE.actor * LINE + 22;
  const headers = (top) => actors.forEach((actor, index) => {
    const [stroke, ink, fill] = actor.colour;
    boxed(labelLines[index], SIZE.actor, ink, x(actor.id) - (colW - 36) / 2, top, colW - 36, headerHeight,
      { strokeColor: stroke, backgroundColor: fill, strokeWidth: 2 });
  });
  const backdropIndex = elements.length;
  headers(headerTop);
  if (grouped) {
    const groups = [...new Set(actors.filter((actor) => actor.group).map((actor) => actor.group))];
    const backdrops = groups.map((group) => {
      const members = actors.filter((actor) => actor.group === group);
      const x1 = x(members[0].id) - colW / 2 + 6;
      const x2 = x(members.at(-1).id) + colW / 2 - 6;
      return { group, x1, x2 };
    });
    const made = backdrops.map(({ group, x1, x2 }) => {
      const box = add("rectangle", nextId("group"), { x: x1, y: headerTop - 34, width: x2 - x1, height: headerHeight + 44,
        strokeColor: "#868e96", strokeStyle: "dashed", strokeWidth: 1, backgroundColor: "#f8f9fa", roundness: { type: 3 } });
      const label = freeText(group, x1 + 12, headerTop - 28, SIZE.tag, "#495057");
      return [box, label];
    }).flat();
    // Draw the backdrops under the headers.
    elements.splice(backdropIndex, 0, ...elements.splice(elements.length - made.length, made.length));
  }

  // Body: first work out each item's height and position, then draw.
  const bodyTop = headerTop + headerHeight + 26;
  const bubble = 14; // half of a step badge
  const messageWidth = (item) => {
    const [from, to] = item.msg;
    return from === to ? colW - 70 : Math.abs(x(to) - x(from)) - 24;
  };
  const labelOf = (item) => textLines(item.msg[2], SIZE.label, Math.max(messageWidth(item), 140));
  const noteBox = (item) => {
    let x1;
    let x2;
    const ids = Array.isArray(item.note) ? item.note : null;
    if (ids && ids.length > 1) {
      x1 = x(ids[0]) - colW * 0.38;
      x2 = x(ids.at(-1)) + colW * 0.38;
    } else {
      const wide = Math.min(colW * 2 - 30, Math.max(colW - 30, measure(item.text.replace(/\n/g, " "), SIZE.note) / 2 + 40));
      if (ids) { x1 = x(ids[0]) - wide / 2; x2 = x1 + wide; }
      else if (item.note.right) { x1 = x(item.note.right) + 14; x2 = x1 + wide; }
      else { x2 = x(item.note.left) - 14; x1 = x2 - wide; }
      if (x1 < 14) { x2 += 14 - x1; x1 = 14; }
      if (x2 > width - 14) { x1 -= x2 - (width - 14); x2 = width - 14; }
    }
    const lines = textLines(item.text, SIZE.note, x2 - x1 - 28);
    return { x1, x2, lines, height: lines.length * SIZE.note * LINE + 20 };
  };

  let step = 0;
  const plan = (items, depth) => {
    const rows = [];
    for (const item of items) {
      if (item.msg) {
        const lines = labelOf(item);
        const self = item.msg[0] === item.msg[1];
        const labelHeight = lines.length * SIZE.label * LINE;
        rows.push({ item, kind: "msg", lines, self, n: ++step, height: self ? Math.max(labelHeight + 22, 44) + 18 : labelHeight + 26 + 24 });
      } else if (item.note) {
        const box = noteBox(item);
        rows.push({ item, kind: "note", box, height: box.height + 16 });
      } else {
        rows.push({ item, kind: "frame", depth, branches: item.branches.map((branch) => ({ branch, rows: plan(branch.items, depth + 1) })) });
      }
    }
    return rows;
  };
  const tagSize = SIZE.tag * LINE;
  const MIN_FRAME = 340;
  const tagWords = { alt: ["IF", "ELSE"], opt: ["IF", "IF"], loop: ["LOOP", "LOOP"], par: ["AT THE SAME TIME", "AND"] };
  const rowsHeight = (rows) => rows.reduce((sum, row) => sum + height(row), 0);
  const branchTag = (row, index) => {
    const label = row.branches[index].branch.label;
    const word = tagWords[row.item.frame][index === 0 ? 0 : 1];
    const [lo, hi] = extent([row]);
    const room = Math.max(hi - lo, MIN_FRAME) - 36;
    return textLines(`${word}${label ? "  " + label : ""}`, SIZE.tag, room);
  };
  const tagHeightOf = (row, index) => branchTag(row, index).length * tagSize + 16;
  const height = (row) => {
    if (row.kind !== "frame") return row.height;
    return 10 + row.branches.reduce((sum, { rows }, index) => sum + tagHeightOf(row, index) + rowsHeight(rows) + 6, 0) + 6;
  };
  const rows = plan(outline.items, 0);
  const bodyHeight = rowsHeight(rows);
  const bottom = bodyTop + bodyHeight + 10;

  // Horizontal extent of rows (for frames).
  function extent(list) {
    let lo = Infinity;
    let hi = -Infinity;
    const take = (a, b) => { lo = Math.min(lo, a); hi = Math.max(hi, b); };
    for (const row of list) {
      if (row.kind === "msg") {
        const [from, to] = row.item.msg;
        take(Math.min(x(from), x(to)) - 4, Math.max(x(from), x(to)) + (row.self ? colW - 20 : 4));
      } else if (row.kind === "note") take(row.box.x1, row.box.x2);
      else for (const { rows: inner } of row.branches) { const [a, b] = extent(inner); take(a - 14, b + 14); }
    }
    return [lo, hi];
  }

  // Draw. Frames first so the lifelines and arrows sit on top of their tint.
  const frames = [];
  const things = [];
  const place = (list, top) => {
    let y = top;
    for (const row of list) {
      if (row.kind !== "frame") {
        const at = y;
        things.push(() => drawRow(row, at));
        y += row.height;
        continue;
      }
      const [lo, hi] = extent([row]);
      let x1 = Math.max(10, lo - 4);
      let x2 = Math.min(width - 10, hi + 4);
      if (x2 - x1 < MIN_FRAME) {
        x2 = Math.min(width - 10, x1 + MIN_FRAME);
        x1 = Math.max(10, x2 - MIN_FRAME);
      }
      const tints = TINTS[row.item.frame];
      let by = y + 10;
      row.branches.forEach(({ rows: inner }, index) => {
        const tagHeight = tagHeightOf(row, index);
        const h = tagHeight + rowsHeight(inner) + 6;
        const top = by;
        frames.push(() => add("rectangle", nextId("branch"), { x: x1, y: top, width: x2 - x1, height: h,
          backgroundColor: tints[index % tints.length], strokeColor: "#868e96", strokeWidth: 1.5, roundness: { type: 3 },
          strokeStyle: index === 0 ? "solid" : "dashed" }));
        const tag = branchTag(row, index).join("\n");
        things.push(() => freeText(tag, x1 + 14, top + 8, SIZE.tag, "#343a40", "left"));
        place(inner, top + tagHeight);
        by += h;
      });
      y += height(row);
    }
  };

  const drawRow = (row, top) => {
    if (row.kind === "note") {
      const { x1, x2, lines, height: h } = row.box;
      boxed(lines, SIZE.note, NOTE.text, x1, top + 8, x2 - x1, h, { strokeColor: NOTE.stroke, backgroundColor: NOTE.fill, strokeWidth: 1.5 });
      return;
    }
    const [from, to, text] = row.item.msg;
    const [stroke, ink] = byId[from].colour;
    const group = nextId("step");
    const self = row.self;
    const x1 = x(from);
    const x2 = x(to);
    const labelHeight = row.lines.length * SIZE.label * LINE;
    const lineY = self ? top + Math.max(labelHeight + 22, 44) / 2 + 4 : top + labelHeight + 26;
    const dir = x2 >= x1 ? 1 : -1;
    const style = row.item.dashed ? "dashed" : "solid";
    const head = row.item.open ? "arrow" : "triangle";
    let arrow;
    if (self) {
      const drop = Math.max(labelHeight + 22, 44) - 14;
      arrow = add("arrow", nextId("arrow"), { x: x1, y: lineY - drop / 2, width: 40, height: drop, points: [[0, 0], [40, 0], [40, drop], [4, drop]],
        strokeColor: stroke, strokeStyle: style, startArrowhead: null, endArrowhead: head, startBinding: null, endBinding: null,
        elbowed: false, lastCommittedPoint: null, groupIds: [group], roundness: { type: 2 } });
      const label = freeText(text, x1 + 54, lineY - labelHeight / 2, SIZE.label, ink, "left", colW - 70, { groupIds: [group] });
      badge(x1 + bubble + 4, lineY - drop / 2, row.n, stroke, group);
      void label;
    } else {
      const end = x2 - dir * 3;
      arrow = add("arrow", nextId("arrow"), { x: x1, y: lineY, width: Math.abs(end - x1), height: 0,
        points: [[0, 0], [end - x1, 0]], strokeColor: stroke, strokeStyle: style, startArrowhead: null, endArrowhead: head,
        startBinding: null, endBinding: null, elbowed: false, lastCommittedPoint: null, groupIds: [group], roundness: null });
      const mid = (x1 + x2) / 2;
      freeText(text, mid, lineY - 18 - labelHeight, SIZE.label, ink, "center", messageWidth(row.item), { groupIds: [group] });
      badge(x1 + dir * (bubble + 6), lineY, row.n, stroke, group);
    }
    return arrow;
  };
  const badge = (cx, cy, n, colour, group) => {
    const id = nextId("badge");
    const circle = add("ellipse", id, { x: cx - bubble, y: cy - bubble, width: bubble * 2, height: bubble * 2, strokeColor: colour,
      backgroundColor: colour, groupIds: [group], strokeWidth: 1, roughness: 0 });
    const props = textProps([String(n)], SIZE.step, "#ffffff", "center");
    const text = add("text", nextId("text"), { ...props, x: cx - props.width / 2, y: cy - props.height / 2, verticalAlign: "middle",
      containerId: id, groupIds: [group] });
    circle.boundElements = [{ type: "text", id: text.id }];
  };

  place(rows, bodyTop);
  for (const frame of frames) frame();
  actors.forEach((actor) => {
    const length = bottom - (headerTop + headerHeight);
    add("line", nextId("lifeline"), { x: x(actor.id), y: headerTop + headerHeight, width: 0, height: length,
      points: [[0, 0], [0, length]], strokeColor: actor.colour[0], strokeStyle: "dashed", strokeWidth: 1, opacity: 55,
      roughness: 0, startBinding: null, endBinding: null, startArrowhead: null, endArrowhead: null });
  });
  for (const thing of things) thing();
  let total = bottom;
  if (step > 8) { headers(bottom); total = bottom + headerHeight; }

  const keys = generateNKeysBetween(null, null, elements.length);
  elements.forEach((element, index) => { element.index = keys[index]; });
  return {
    scene: { type: "excalidraw", version: 2, source: "https://excalidraw.com", elements,
      appState: { gridSize: null, viewBackgroundColor: "#ffffff" }, files: {} },
    width, height: total + 30,
  };
}

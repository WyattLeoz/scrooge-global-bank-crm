// Shared by the sequence and flow layouts: the sizes and colours, and the helpers that make Excalidraw elements.
import { generateNKeysBetween } from "fractional-indexing";
import { measure, WRAP } from "./text.mjs";

export const FONT = 5; // Excalifont
export const LINE = 1.25;
export const SIZE = { label: 19, note: 17, actor: 19, tag: 17, step: 15, title: 28 };

// stroke, dark text, light fill. One per actor, in the order they appear.
export const PALETTE = [
  ["#1971c2", "#1864ab", "#d0ebff"], ["#9c36b5", "#862e9c", "#f3d9fa"], ["#0c8599", "#0b7285", "#c5f6fa"],
  ["#e8590c", "#c2410c", "#ffe8cc"], ["#2f9e44", "#2b8a3e", "#d3f9d8"], ["#c2255c", "#a61e4d", "#ffdeeb"],
  ["#3b5bdb", "#364fc7", "#dbe4ff"], ["#495057", "#343a40", "#e9ecef"], ["#5c940d", "#4a7c0b", "#e9fac8"],
];
export const NOTE = { fill: "#fff3bf", stroke: "#d4a017", text: "#4a3b00" };
export const INK = "#1e1e1e";

function hash(text) {
  let h = 2166136261;
  for (const ch of text) h = Math.imul(h ^ ch.codePointAt(0), 16777619);
  return (h >>> 0) % 2000000000 + 1;
}

export function createScene() {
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


  const finish = () => {
    const keys = generateNKeysBetween(null, null, elements.length);
    elements.forEach((element, index) => { element.index = keys[index]; });
    return { type: "excalidraw", version: 2, source: "https://excalidraw.com", elements,
      appState: { gridSize: null, viewBackgroundColor: "#ffffff" }, files: {} };
  };
  return { elements, add, nextId, textLines, textProps, freeText, boxed, finish };
}

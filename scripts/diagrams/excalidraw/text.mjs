// Text measuring for the layout: the advance widths of the Excalifont that Excalidraw draws with. The full font
// is 23 MB (it carries CJK), so it is cut down to Latin text and the punctuation the diagrams use.
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import opentype from "opentype.js";
import subsetFont from "subset-font";

export const FONT_FILE = fileURLToPath(new URL("node_modules/@excalidraw/utils/dist/prod/assets/Excalifont.ttf", import.meta.url));
const CHARACTERS = Array.from({ length: 0x7e - 0x20 + 1 }, (_, i) => String.fromCodePoint(0x20 + i)).join("")
  + "·×–—‘’“”…→←↔≥≤≈✓•";
let font;
const cache = new Map();

export async function loadFont() {
  if (!font) {
    const subset = await subsetFont(readFileSync(FONT_FILE), CHARACTERS, { targetFormat: "truetype" });
    font = opentype.parse(subset.buffer.slice(subset.byteOffset, subset.byteOffset + subset.byteLength));
  }
  return font;
}

export function missingGlyphs(text) {
  return [...new Set(text)].filter((ch) => !CHARACTERS.includes(ch) && ch !== "\n");
}

export function measure(text, size) {
  const key = `${size}|${text}`;
  if (!cache.has(key)) cache.set(key, font.getAdvanceWidth(text, size));
  return cache.get(key);
}

// Greedy word wrap to a pixel width; a word wider than the line stays whole.
export function WRAP(text, size, width) {
  const lines = [];
  let line = "";
  for (const word of text.split(/(?<=[ /-])/)) {
    const candidate = line + word;
    if (line && measure(candidate.trimEnd(), size) > width) {
      lines.push(line.trimEnd());
      line = word;
    } else line = candidate;
  }
  lines.push(line.trimEnd());
  return lines;
}

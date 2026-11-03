// Starts a new diagram from an outline: node scaffold.mjs outline.json out.excalidraw
// The outline format is described at the top of sequence.mjs. Edit the result in Excalidraw; it is the source.
import { readFileSync, writeFileSync } from "node:fs";
import { buildScene } from "./sequence.mjs";
import { loadFont } from "./text.mjs";

const [outline, out] = process.argv.slice(2);
if (!outline || !out) {
  console.error("usage: node scaffold.mjs outline.json out.excalidraw");
  process.exit(2);
}
await loadFont();
const { scene } = buildScene(JSON.parse(readFileSync(outline, "utf8")));
writeFileSync(out, JSON.stringify(scene, null, 2) + "\n");
console.log(`wrote ${out}`);

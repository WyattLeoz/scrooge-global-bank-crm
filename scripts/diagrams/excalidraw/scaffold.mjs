// Starts a new diagram from an outline: node scaffold.mjs outline.json out.excalidraw
// A sequence outline (actors and items) is described at the top of sequence.mjs, a flow outline (nodes and edges) in flow.mjs. Edit the result in Excalidraw; it is the source.
import { readFileSync, writeFileSync } from "node:fs";
import { buildScene } from "./sequence.mjs";
import { buildFlow } from "./flow.mjs";
import { loadFont } from "./text.mjs";

const [outline, out] = process.argv.slice(2);
if (!outline || !out) {
  console.error("usage: node scaffold.mjs outline.json out.excalidraw");
  process.exit(2);
}
await loadFont();
const spec = JSON.parse(readFileSync(outline, "utf8"));
const { scene } = spec.nodes ? buildFlow(spec) : buildScene(spec);
writeFileSync(out, JSON.stringify(scene, null, 2) + "\n");
console.log(`wrote ${out}`);

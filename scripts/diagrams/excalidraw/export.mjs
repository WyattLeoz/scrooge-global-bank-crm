// Exports each <name>.excalidraw in a folder to <name>.svg and <name>.png beside it.
//
//   node export.mjs <folder>           write the SVG and PNG of every .excalidraw file
//   node export.mjs <folder> --check   exit 1 when any SVG or PNG is missing or not what the source renders to
//
// Both outputs record the SHA-256 of the .excalidraw file they came from (an XML comment in the SVG, a tEXt
// chunk in the PNG), so scripts/diagrams/sequences.py can tell a stale picture without Node.
import { createHash } from "node:crypto";
import { readFileSync, readdirSync, writeFileSync, existsSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, basename } from "node:path";
import { crc32 } from "node:zlib";
import { JSDOM } from "jsdom";
import { Resvg } from "@resvg/resvg-js";
import subsetFont from "subset-font";
import { exportScene } from "@excalidraw/utils";
import { FONT_FILE, loadFont, measure } from "./text.mjs";

const PNG_SCALE = 1;
const PADDING = 24;
const SOURCE_KEY = "excalidraw-sha256";

export const sha256 = (bytes) => createHash("sha256").update(bytes).digest("hex");

async function renderSvg(scene) {
  await loadFont();
  const { document } = new JSDOM("<!doctype html><html><body></body></html>").window;
  const svg = await exportScene({
    type: "svg",
    data: { elements: scene.elements, appState: { viewBackgroundColor: scene.appState?.viewBackgroundColor ?? "#ffffff" }, files: null },
    config: {
      canvasBackgroundColor: "#ffffff", padding: PADDING, skipInliningFonts: true,
      environment: {
        document, loadFonts: async () => {},
        textMetrics: { getLineWidth: (text, font) => measure(text, Number(/(\d+(?:\.\d+)?)px/.exec(font)?.[1] ?? 16)) },
      },
    },
  });
  return svg.outerHTML;
}

// The font is embedded as the glyphs the picture uses, so it looks the same wherever the SVG is shown.
async function withFont(svg, scene) {
  const used = [...new Set(scene.elements.filter((e) => e.type === "text" && !e.isDeleted).map((e) => e.text).join(""))].join("");
  const woff2 = await subsetFont(readFileSync(FONT_FILE), used, { targetFormat: "woff2" });
  const face = `@font-face { font-family: "Excalifont"; src: url(data:font/woff2;base64,${Buffer.from(woff2).toString("base64")}) format("woff2"); }`;
  return svg.replace(/(<style class="style-fonts">)[\s\S]*?(<\/style>)/, `$1${face}$2`);
}

function pngWithSource(png, digest) {
  const chunk = (type, data) => {
    const body = Buffer.concat([Buffer.from(type), data]);
    const out = Buffer.alloc(12 + data.length);
    out.writeUInt32BE(data.length, 0);
    body.copy(out, 4);
    out.writeUInt32BE(crc32(body), 8 + data.length);
    return out;
  };
  const ihdrEnd = 8 + 12 + png.readUInt32BE(8);
  const text = chunk("tEXt", Buffer.from(`${SOURCE_KEY}\0${digest}`, "latin1"));
  return Buffer.concat([png.subarray(0, ihdrEnd), text, png.subarray(ihdrEnd)]);
}

async function renderPng(svg, scene) {
  const used = [...new Set(scene.elements.filter((e) => e.type === "text").map((e) => e.text).join(""))].join("");
  const scratch = mkdtempSync(join(tmpdir(), "excalifont-"));
  try {
    const fontFile = join(scratch, "Excalifont.ttf");
    writeFileSync(fontFile, await subsetFont(readFileSync(FONT_FILE), used, { targetFormat: "truetype" }));
    const resvg = new Resvg(svg, {
      fitTo: { mode: "zoom", value: PNG_SCALE }, background: "#ffffff",
      font: { fontFiles: [fontFile], loadSystemFonts: false, defaultFontFamily: "Excalifont" },
    });
    return Buffer.from(resvg.render().asPng());
  } finally {
    rmSync(scratch, { recursive: true, force: true });
  }
}

export async function render(path) {
  const bytes = readFileSync(path);
  const digest = sha256(bytes);
  const scene = JSON.parse(bytes.toString("utf8"));
  const plain = await withFont(await renderSvg(scene), scene);
  const svg = plain.replace(/^(<svg[^>]*>)/, `$1<!-- ${SOURCE_KEY}: ${digest} -->`);
  const png = pngWithSource(await renderPng(plain, scene), digest);
  return { svg, png };
}

async function main() {
  const [folder, flag] = process.argv.slice(2);
  if (!folder || (flag && flag !== "--check")) {
    console.error("usage: node export.mjs <folder> [--check]");
    process.exit(2);
  }
  const sources = readdirSync(folder).filter((name) => name.endsWith(".excalidraw")).sort();
  let stale = 0;
  for (const name of sources) {
    const stem = basename(name, ".excalidraw");
    const { svg, png } = await render(join(folder, name));
    const svgPath = join(folder, `${stem}.svg`);
    const pngPath = join(folder, `${stem}.png`);
    if (flag === "--check") {
      // The PNG is rasterised by resvg, whose output can differ between platforms: only the source it records is compared.
      const svgOk = existsSync(svgPath) && readFileSync(svgPath, "utf8") === svg;
      const pngOk = existsSync(pngPath) && readFileSync(pngPath).includes(Buffer.from(`${SOURCE_KEY}\0${sha256(readFileSync(join(folder, name)))}`));
      if (!svgOk || !pngOk) {
        console.error(`stale: ${stem}${svgOk ? "" : ".svg"}${pngOk ? "" : ".png"}`);
        stale += 1;
      }
    } else {
      writeFileSync(svgPath, svg);
      writeFileSync(pngPath, png);
      console.log(`exported ${stem}`);
    }
  }
  if (stale) process.exit(1);
  console.log(`${sources.length} diagrams ${flag === "--check" ? "are up to date" : "exported"}`);
}

if (import.meta.url === `file://${process.argv[1]}`) await main();

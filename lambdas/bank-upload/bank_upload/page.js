"use strict";
(function () {
  const MAX_BYTES = 1048576;
  const list = document.getElementById("scenarios");
  const scenarioForm = document.getElementById("scenario-form");
  const sendScenario = document.getElementById("send-scenario");
  const ownForm = document.getElementById("own-form");
  const sendOwn = document.getElementById("send-own");
  const input = document.getElementById("file");
  const drop = document.getElementById("drop");
  const prompt = document.getElementById("drop-prompt");
  const sub = document.getElementById("drop-sub");
  const status = document.getElementById("status");
  let file = null;

  function reveal() {
    const still = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    status.scrollIntoView({ block: "nearest", behavior: still ? "auto" : "smooth" });
  }

  function say(kind, text) {
    status.className = kind;
    status.textContent = text || "";
    if (text) reveal();
  }

  function busy(button, on) {
    sendScenario.disabled = on || !list.querySelector("input:checked");
    sendOwn.disabled = on;
    button.classList.toggle("busy", on);
  }

  function element(tag, text, className) {
    const node = document.createElement(tag);
    if (text) node.textContent = text;
    if (className) node.className = className;
    return node;
  }

  function sent(keys, extra) {
    status.className = "ok";
    status.textContent = "";
    status.append(keys.length > 1 ? "Sent, in this order:" : "Sent:");
    const names = element("ul");
    keys.forEach(function (key) {
      const item = element("li");
      item.append(element("code", key.replace(/^inbound\//, "")));
      names.append(item);
    });
    status.append(names);
    extra.forEach(function (part) { status.append(part); });
    reveal();
  }

  async function postJson(path, body) {
    const response = await fetch(path, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    });
    const answer = await response.json().catch(function () { return {}; });
    return { ok: response.ok, answer: answer };
  }

  // Viewing a scenario file.
  const EYE = '<path d="M2.062 12.348a1 1 0 0 1 0-.696 10.75 10.75 0 0 1 19.876 0 1 1 0 0 1 0 .696 10.75 10.75 0 0 1-19.876 0"/><circle cx="12" cy="12" r="3"/>';
  const DOWNLOAD = '<path d="M12 15V3"/><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><path d="m7 10 5 5 5-5"/>';
  const viewer = document.getElementById("viewer");
  const viewerTitle = document.getElementById("viewer-title");
  const viewerSub = document.getElementById("viewer-sub");
  const viewerBody = document.getElementById("viewer-body");
  const viewerDownload = document.getElementById("viewer-download");
  document.getElementById("viewer-close").addEventListener("click", function () { viewer.close(); });
  viewer.addEventListener("click", function (event) { if (event.target === viewer) viewer.close(); });

  function icon(paths) {
    const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    svg.setAttribute("viewBox", "0 0 24 24");
    svg.setAttribute("fill", "none");
    svg.setAttribute("stroke", "currentColor");
    svg.setAttribute("stroke-width", "2");
    svg.setAttribute("stroke-linecap", "round");
    svg.setAttribute("stroke-linejoin", "round");
    svg.setAttribute("aria-hidden", "true");
    svg.innerHTML = paths;
    return svg;
  }

  function fileUrl(id, name, download) {
    return "/scenario-file?scenario=" + encodeURIComponent(id) + "&file=" + encodeURIComponent(name) + (download ? "&download=1" : "");
  }

  function csvTable(text) {
    const table = element("table", null, "csv");
    const lines = text.replace(/\r?\n$/, "").split(/\r?\n/);
    const width = (lines[0] || "").split(",").length;
    lines.forEach(function (line, index) {
      const cells = line.split(",");
      const row = element("tr", null, cells[0] === "TRAILER" ? "trailer" : "");
      const number = element(index === 0 ? "th" : "td", String(index + 1), "n");
      row.append(number);
      cells.forEach(function (cell) {
        const td = element(index === 0 ? "th" : "td", cell);
        if (cell.indexOf("\uFFFD") !== -1) td.className = "bad";
        row.append(td);
      });
      if (index > 0 && cells[0] !== "TRAILER" && cells.length !== width) {
        row.lastChild.className = "bad";
      }
      if (index === 0) {
        const head = element("thead");
        head.append(row);
        table.append(head);
      } else {
        if (!table.tBodies.length) table.append(element("tbody"));
        table.tBodies[0].append(row);
      }
    });
    return table;
  }

  async function show(scenario, name) {
    viewerTitle.textContent = name;
    viewerSub.textContent = scenario.title + " · " + scenario.expect;
    viewerDownload.href = fileUrl(scenario.id, name, true);
    viewerBody.textContent = "";
    viewerBody.append(element("p", "Loading…", "hint"));
    viewer.showModal();
    try {
      const response = await fetch(fileUrl(scenario.id, name, false));
      if (!response.ok) throw new Error(String(response.status));
      const bytes = new Uint8Array(await response.arrayBuffer());
      viewerBody.textContent = "";
      if (bytes.length === 0) {
        viewerBody.append(element("p", "This file is empty: 0 bytes, not even a header.", "hint"));
      } else if (bytes[0] === 0x50 && bytes[1] === 0x4b) {
        viewerBody.append(element("p", "This is an Excel spreadsheet (a zip file inside), not text, so it can't be shown here. Download it to open it.", "hint"));
      } else {
        const text = new TextDecoder("utf-8").decode(bytes);
        if (name.endsWith(".csv")) {
          if (text.indexOf("\uFFFD") !== -1) {
            viewerBody.append(element("p", "Part of this file is not valid UTF-8; the broken characters show as \uFFFD.", "hint"));
          }
          viewerBody.append(csvTable(text));
        } else {
          viewerBody.append(element("pre", text, "raw"));
        }
      }
    } catch (error) {
      viewerBody.textContent = "";
      viewerBody.append(element("p", "The file could not be loaded. Try again.", "hint"));
    }
  }

  // Ready-made scenarios.
  fetch("/scenarios").then(function (response) { return response.json(); }).then(function (scenarios) {
    list.textContent = "";
    scenarios.forEach(function (scenario, index) {
      const label = element("label", null, "scenario");
      const radio = element("input");
      radio.type = "radio";
      radio.name = "scenario";
      radio.value = scenario.id;
      const text = element("span");
      text.append(element("b", scenario.title), element("small", scenario.expect));
      const files = element("span", null, "files");
      scenario.files.forEach(function (name) {
        const row = element("span", null, "file");
        row.append(element("code", name));
        const view = element("button", null, "ghost");
        view.type = "button";
        view.append(icon(EYE), "View");
        view.setAttribute("aria-label", "View " + name);
        view.addEventListener("click", function (event) { event.preventDefault(); show(scenario, name); });
        const save = element("a", null, "ghost");
        save.href = fileUrl(scenario.id, name, true);
        save.append(icon(DOWNLOAD), "Download");
        save.setAttribute("aria-label", "Download " + name);
        save.addEventListener("click", function (event) { event.stopPropagation(); });
        row.append(view, save);
        files.append(row);
      });
      text.append(files);
      label.append(radio, text);
      list.append(label);
      if (index === 0) radio.checked = true;
    });
    sendScenario.disabled = false;
  }).catch(function () {
    list.textContent = "";
    list.append(element("p", "The scenarios could not be loaded. Reload the page to try again.", "hint"));
  });

  scenarioForm.addEventListener("submit", async function (event) {
    event.preventDefault();
    const chosen = list.querySelector("input:checked");
    if (!chosen) return say("bad", "Choose a scenario.");
    busy(sendScenario, true);
    try {
      say("info", "Sending…");
      const result = await postJson("/send-scenario", { scenario: chosen.value });
      if (!result.ok) return say("bad", result.answer.error || "The bank could not send the scenario.");
      const parts = [element("span", "Expected: " + result.answer.expect + " ")];
      if (result.answer.clientUrl) {
        const link = element("a", "Open the client in the CRM");
        link.href = result.answer.clientUrl;
        link.target = "_blank";
        link.rel = "noopener";
        parts.push(link, element("span", " to see imported transactions."));
      }
      sent(result.answer.keys, parts);
    } catch (error) {
      say("bad", "Something went wrong while sending. Check your connection and try again.");
    } finally {
      busy(sendScenario, false);
    }
  });

  // A person's own file.
  function choose(chosen) {
    file = chosen || null;
    prompt.textContent = file ? file.name : "Choose a CSV file or drop it here";
    prompt.className = file ? "chosen" : "prompt";
    sub.textContent = file ? Math.max(1, Math.round(file.size / 1024)) + " KB · click to change" : "Up to 1 MB";
  }

  drop.addEventListener("click", function () { input.click(); });
  input.addEventListener("change", function () { choose(input.files[0]); input.value = ""; });
  ["dragenter", "dragover"].forEach(function (name) {
    drop.addEventListener(name, function (event) { event.preventDefault(); drop.classList.add("dragging"); });
  });
  ["dragleave", "drop"].forEach(function (name) {
    drop.addEventListener(name, function () { drop.classList.remove("dragging"); });
  });
  drop.addEventListener("drop", function (event) {
    event.preventDefault();
    if (event.dataTransfer && event.dataTransfer.files.length) choose(event.dataTransfer.files[0]);
  });

  async function sha256Base64(buffer) {
    const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", buffer));
    let binary = "";
    digest.forEach(function (b) { binary += String.fromCharCode(b); });
    return btoa(binary);
  }

  ownForm.addEventListener("submit", async function (event) {
    event.preventDefault();
    if (!file) return say("bad", "Choose a CSV file.");
    if (!file.name.toLowerCase().endsWith(".csv")) return say("bad", "The file must be a .csv file.");
    if (file.size === 0 || file.size > MAX_BYTES) return say("bad", "The file must be between 1 byte and 1 MB.");
    busy(sendOwn, true);
    try {
      say("info", "Checking the file…");
      const buffer = await file.arrayBuffer();
      const result = await postJson("/upload-link", { size: file.size, sha256: await sha256Base64(buffer) });
      if (!result.ok) return say("bad", result.answer.error || "The bank could not prepare the upload.");
      say("info", "Sending…");
      const put = await fetch(result.answer.url, { method: "PUT", headers: result.answer.headers, body: buffer });
      if (!put.ok) return say("bad", "The upload was refused (HTTP " + put.status + "). Try again.");
      sent([result.answer.key], [element("span", "The CRM imports it within 5 minutes.")]);
      choose(null);
    } catch (error) {
      say("bad", "Something went wrong while sending. Check your connection and try again.");
    } finally {
      busy(sendOwn, false);
    }
  });
})();

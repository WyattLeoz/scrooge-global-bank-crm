// Meeting Prep - Precision Ledger frontend for services/meeting-copilot.
//
// Plain vanilla JS, no build step or framework - same "static resources
// served by Spring Boot itself" pattern account-mgmt already uses
// (src/main/resources/static/accounts.html). Talks only to this service's
// real /api/v1/... endpoints; nothing here is a canned/fake response.
//
// Auth: the dev-only Basic-auth scheme SecurityConfig documents (any
// username is accepted as the Agent's UUID). AGENT_ID matches the seeded
// demo Agent (Maya Lim) - see infrastructure/demo/DemoDataSeeder.

const AGENT_ID = "11111111-1111-4111-8111-111111111111";

const DOCUMENT_KIND_LABEL = {
  MEETING_BRIEF: "Meeting Brief",
  TALKING_POINTS: "Talking Points",
  FOLLOW_UP_EMAIL: "Follow-up Email",
  CLIENT_RECAP: "Client Recap",
  ACTION_ITEM_SUMMARY: "Action Item Summary",
  PROPOSAL_OUTLINE: "Proposal Outline",
};

const DOCUMENT_STATUS_META = {
  NOT_GENERATED: { pill: "pill-neutral", label: "Not generated" },
  GENERATING: { pill: "pill-pending", label: "Generating" },
  READY_FOR_REVIEW: { pill: "pill-pending", label: "Ready for review" },
  NEEDS_REVIEW: { pill: "pill-warn", label: "Needs review" },
  APPROVED: { pill: "pill-ok", label: "Approved" },
  GENERATION_FAILED: { pill: "pill-warn", label: "Generation failed" },
};

const SOURCE_KIND_META = {
  CRM_PROFILE: { icon: "\u{1F5C2}️", label: "CRM profile" },
  CRM_GOAL: { icon: "\u{1F3AF}", label: "CRM goal" },
  CRM_NOTE: { icon: "\u{1F5C2}️", label: "CRM note" },
  CRM_DOCUMENT_STATUS: { icon: "\u{1F4C4}", label: "Document status" },
  CRM_INTERACTION: { icon: "\u{1F4AC}", label: "CRM interaction" },
  BANK_TRANSACTION_SUMMARY: { icon: "\u{1F4B3}", label: "Transaction" },
  GMAIL_THREAD: { icon: "✉️", label: "Gmail" },
  CALENDAR_EVENT: { icon: "\u{1F4C5}", label: "Calendar event" },
  ZOOM_MEETING_NOTE: { icon: "\u{1F3A5}", label: "Zoom note" },
};

/**
 * Where a CRM/bank-origin citation conceptually lives, shown in the source modal in place
 * of a link. client-management (the service that actually owns client records) has no
 * frontend anywhere in this repo yet, so there is nothing real to link to - this names the
 * location instead of fabricating a deep link to a page that doesn't exist.
 */
const CRM_LOCATION_HINT = {
  CRM_PROFILE: "Lives in Client Management → Clients → Profile",
  CRM_GOAL: "Lives in Client Management → Clients → Profile → Goals",
  CRM_NOTE: "Lives in Client Management → Clients → Activity",
  CRM_DOCUMENT_STATUS: "Lives in Client Management → Clients → Profile → Documents",
  CRM_INTERACTION: "Lives in Client Management → Clients → Activity",
  BANK_TRANSACTION_SUMMARY: "Lives in the bank's transaction system (read-only)",
};

/**
 * Real brand marks for the Connectors screen, fetched from Simple Icons (CC0-licensed
 * icon shapes; https://simpleicons.org) and inlined so the page needs no runtime CDN
 * fetch. Colored with each brand's own published color, not the generic emoji placeholders
 * this replaced.
 */
const CONNECTOR_ICON_SVG = {
  gmail: '<svg viewBox="0 0 24 24" width="18" height="18" xmlns="http://www.w3.org/2000/svg"><path fill="#EA4335" d="M24 5.457v13.909c0 .904-.732 1.636-1.636 1.636h-3.819V11.73L12 16.64l-6.545-4.91v9.273H1.636A1.636 1.636 0 0 1 0 19.366V5.457c0-2.023 2.309-3.178 3.927-1.964L5.455 4.64 12 9.548l6.545-4.91 1.528-1.145C21.69 2.28 24 3.434 24 5.457z"/></svg>',
  googleCalendar: '<svg viewBox="0 0 24 24" width="18" height="18" xmlns="http://www.w3.org/2000/svg"><path fill="#4285F4" d="M18.316 5.684H24v12.632h-5.684V5.684zM5.684 24h12.632v-5.684H5.684V24zM18.316 5.684V0H1.895A1.894 1.894 0 0 0 0 1.895v16.421h5.684V5.684h12.632zm-7.207 6.25v-.065c.272-.144.5-.349.687-.617s.279-.595.279-.982c0-.379-.099-.72-.3-1.025a2.05 2.05 0 0 0-.832-.714 2.703 2.703 0 0 0-1.197-.257c-.6 0-1.094.156-1.481.467-.386.311-.65.671-.793 1.078l1.085.452c.086-.249.224-.461.413-.633.189-.172.445-.257.767-.257.33 0 .602.088.816.264a.86.86 0 0 1 .322.703c0 .33-.12.589-.36.778-.24.19-.535.284-.886.284h-.567v1.085h.633c.407 0 .748.109 1.02.327.272.218.407.499.407.843 0 .336-.129.614-.387.832s-.565.327-.924.327c-.351 0-.651-.103-.897-.311-.248-.208-.422-.502-.521-.881l-1.096.452c.178.616.505 1.082.977 1.401.472.319.984.478 1.538.477a2.84 2.84 0 0 0 1.293-.291c.382-.193.684-.458.902-.794.218-.336.327-.72.327-1.149 0-.429-.115-.797-.344-1.105a2.067 2.067 0 0 0-.881-.689zm2.093-1.931l.602.913L15 10.045v5.744h1.187V8.446h-.827l-2.158 1.557zM22.105 0h-3.289v5.184H24V1.895A1.894 1.894 0 0 0 22.105 0zm-3.289 23.5l4.684-4.684h-4.684V23.5zM0 22.105C0 23.152.848 24 1.895 24h3.289v-5.184H0v3.289z"/></svg>',
  zoom: '<svg viewBox="0 0 24 24" width="18" height="18" xmlns="http://www.w3.org/2000/svg"><path fill="#2D8CFF" d="M5.033 14.649H.743a.74.74 0 0 1-.686-.458.74.74 0 0 1 .16-.808L3.19 10.41H1.06A1.06 1.06 0 0 1 0 9.35h3.957c.301 0 .57.18.686.458a.74.74 0 0 1-.161.808L1.51 13.59h2.464c.585 0 1.06.475 1.06 1.06zM24 11.338c0-1.14-.927-2.066-2.066-2.066-.61 0-1.158.265-1.537.686a2.061 2.061 0 0 0-1.536-.686c-1.14 0-2.066.926-2.066 2.066v3.311a1.06 1.06 0 0 0 1.06-1.06v-2.251a1.004 1.004 0 0 1 2.013 0v2.251c0 .586.474 1.06 1.06 1.06v-3.311a1.004 1.004 0 0 1 2.012 0v2.251c0 .586.475 1.06 1.06 1.06zM16.265 12a2.728 2.728 0 1 1-5.457 0 2.728 2.728 0 0 1 5.457 0zm-1.06 0a1.669 1.669 0 1 0-3.338 0 1.669 1.669 0 0 0 3.338 0zm-4.82 0a2.728 2.728 0 1 1-5.458 0 2.728 2.728 0 0 1 5.457 0zm-1.06 0a1.669 1.669 0 1 0-3.338 0 1.669 1.669 0 0 0 3.338 0z"/></svg>',
  googleDrive: '<svg viewBox="0 0 24 24" width="18" height="18" xmlns="http://www.w3.org/2000/svg"><path fill="#00AC47" d="M12.01 1.485c-2.082 0-3.754.02-3.743.047.01.02 1.708 3.001 3.774 6.62l3.76 6.574h3.76c2.081 0 3.753-.02 3.742-.047-.005-.02-1.708-3.001-3.775-6.62l-3.76-6.574zm-4.76 1.73a789.828 789.861 0 0 0-3.63 6.319L0 15.868l1.89 3.298 1.885 3.297 3.62-6.335 3.618-6.33-1.88-3.287C8.1 4.704 7.255 3.22 7.25 3.214zm2.259 12.653-.203.348c-.114.198-.96 1.672-1.88 3.287a423.93 423.948 0 0 1-1.698 2.97c-.01.026 3.24.042 7.222.042h7.244l1.796-3.157c.992-1.734 1.85-3.23 1.906-3.323l.104-.167h-7.249z"/></svg>',
};

// ---------------------------------------------------------------- fetch

function authHeader() {
  return "Basic " + btoa(AGENT_ID + ":console");
}

async function api(path, method, body) {
  const response = await fetch(path, {
    method: method || "GET",
    headers: Object.assign(
      { Authorization: authHeader() },
      body ? { "Content-Type": "application/json" } : {}
    ),
    body: body ? JSON.stringify(body) : undefined,
  });
  if (response.status === 204) return null;
  const text = await response.text();
  const data = text ? JSON.parse(text) : null;
  if (!response.ok) {
    const message = (data && (data.detail || data.title)) || response.statusText || "Request failed";
    const error = new Error(message);
    error.status = response.status;
    throw error;
  }
  return data;
}

async function apiBlob(path) {
  const response = await fetch(path, { headers: { Authorization: authHeader() } });
  if (!response.ok) throw new Error("Download failed (" + response.status + ")");
  return response.blob();
}

// ---------------------------------------------------------------- helpers

function escapeHtml(text) {
  return text.replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

/** Renders the stub/Claude output's small Markdown subset: "## " headers, "- " bullets, blank-separated paragraphs. */
function renderMarkup(text, headingTag) {
  const tag = headingTag || "h3";
  const lines = (text || "").split("\n");
  let html = "";
  let inList = false;
  const closeList = () => { if (inList) { html += "</ul>"; inList = false; } };
  for (const raw of lines) {
    const line = raw.trim();
    if (line.startsWith("## ")) {
      closeList();
      html += `<${tag}>${escapeHtml(line.slice(3))}</${tag}>`;
    } else if (line.startsWith("- ")) {
      if (!inList) { html += "<ul>"; inList = true; }
      html += `<li>${escapeHtml(line.slice(2))}</li>`;
    } else if (line === "") {
      closeList();
    } else {
      closeList();
      html += `<p>${escapeHtml(line)}</p>`;
    }
  }
  closeList();
  return html;
}

function fmtDateTime(iso) {
  if (!iso) return "";
  return new Intl.DateTimeFormat("en-SG", {
    year: "numeric", month: "short", day: "2-digit", hour: "2-digit", minute: "2-digit", timeZone: "Asia/Singapore",
  }).format(new Date(iso));
}

function toast(message, warn) {
  const root = document.getElementById("toast");
  const el = document.createElement("div");
  el.className = "toast-item" + (warn ? " warn" : "");
  el.textContent = message;
  root.appendChild(el);
  setTimeout(() => el.remove(), 5000);
}

function el(tag, className, html) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (html !== undefined) node.innerHTML = html;
  return node;
}

// ---------------------------------------------------------------- source modal

/** SourceCitationResponse (chat) uses sourceType/sourceId; SourceReferenceResponse (document) uses sourceKind/sourceRef - same shape, different field names. */
function normalizeSource(source) {
  return {
    kind: source.sourceType || source.sourceKind,
    ref: source.sourceId || source.sourceRef,
    title: source.title,
    timestamp: source.timestamp || source.occurredAt,
    url: source.sourceUrl,
  };
}

function openSourceModal(rawSource) {
  const source = normalizeSource(rawSource);
  const meta = SOURCE_KIND_META[source.kind] || { icon: "\u{1F4CE}", label: source.kind };
  const root = document.getElementById("modalRoot");
  root.innerHTML = "";
  const backdrop = el("div", "modal-backdrop");
  const modal = el("div", "modal");
  modal.innerHTML = `
    <div class="modal-head">
      <div class="title">${meta.icon} ${escapeHtml(meta.label)}</div>
      <button class="modal-close" aria-label="Close">&times;</button>
    </div>
    <div class="modal-body">
      <div class="field-row"><span class="k">Title</span><span class="v">${escapeHtml(source.title || meta.label)}</span></div>
      <div class="field-row"><span class="k">Date &amp; time</span><span class="v">${fmtDateTime(source.timestamp)}</span></div>
      <div class="field-row"><span class="k">Reference</span><span class="v" style="font-family:var(--font-mono)">${escapeHtml(source.ref || "")}</span></div>
    </div>
    <div class="modal-foot"></div>
  `;
  const foot = modal.querySelector(".modal-foot");
  if (source.url) {
    const link = el("a", "btn btn-secondary btn-sm", `Open source &#8599;`);
    link.href = source.url;
    link.target = "_blank";
    link.rel = "noopener";
    foot.appendChild(link);
  } else if (CRM_LOCATION_HINT[source.kind]) {
    foot.appendChild(el("span", "empty-note", CRM_LOCATION_HINT[source.kind]));
  } else {
    foot.appendChild(el("span", "empty-note", "No external link for this source."));
  }
  modal.querySelector(".modal-close").addEventListener("click", () => (root.innerHTML = ""));
  backdrop.addEventListener("click", (e) => { if (e.target === backdrop) root.innerHTML = ""; });
  backdrop.appendChild(modal);
  root.appendChild(backdrop);
}

// ---------------------------------------------------------------- nav / breadcrumb

function setActiveNav(routeName) {
  document.querySelectorAll("#mainNav a[data-route]").forEach((a) => a.classList.toggle("active", a.dataset.route === routeName));
}

function setBreadcrumb(html) {
  document.getElementById("breadcrumb").innerHTML = html;
}

// ---------------------------------------------------------------- chat view

async function renderChat() {
  setActiveNav("chat");
  const content = document.getElementById("content");
  content.innerHTML = "";

  let meetings;
  try {
    meetings = (await api("/api/v1/meetings")).items;
  } catch (e) {
    content.appendChild(el("div", "empty-note", "Couldn't load meetings: " + escapeHtml(e.message)));
    return;
  }

  if (!meetings.length) {
    setBreadcrumb("Meeting Prep");
    content.appendChild(el(
      "div", "empty-note",
      "No upcoming meetings. Run <code>run-local.ps1</code> (local profile) to seed a demo meeting."
    ));
    return;
  }

  const meeting = meetings[0];
  setBreadcrumb(`Meeting Prep &rsaquo; <b>${escapeHtml(meeting.title)}</b>`);

  const header = el("div", "meeting-header");
  header.innerHTML = `
    <div>
      <h1 class="meeting-title">${escapeHtml(meeting.title)}</h1>
      <div class="meeting-meta">${fmtDateTime(meeting.scheduledStart)} &middot; ${escapeHtml(meeting.origin)}</div>
    </div>
    <button class="btn btn-secondary" disabled title="Client profile view is owned by a different module">View client profile</button>
  `;
  content.appendChild(header);

  const quickActions = el("div", "quick-actions");
  const actions = [
    ["Prepare meeting brief", "Prepare a meeting brief for this client."],
    ["Summarise recent activity", "Summarise this client's recent activity."],
    ["Draft follow-up email", "Draft a follow-up email for after this meeting."],
  ];
  for (const [label, prompt] of actions) {
    const btn = el("button", "btn btn-secondary", escapeHtml(label));
    btn.addEventListener("click", () => sendMessage(meeting.id, prompt));
    quickActions.appendChild(btn);
  }
  content.appendChild(quickActions);

  const card = el("div", "card chat-card");
  card.id = "chatMessages";
  content.appendChild(card);

  const composerCard = el("div", "card");
  composerCard.style.marginTop = "12px";
  const composer = el("div", "composer");
  const input = el("input");
  input.placeholder = "Ask about this client...";
  const sendBtn = el("button", "btn btn-primary", "Send");
  const submit = () => {
    const value = input.value.trim();
    if (!value) return;
    input.value = "";
    sendMessage(meeting.id, value);
  };
  sendBtn.addEventListener("click", submit);
  input.addEventListener("keydown", (e) => { if (e.key === "Enter") submit(); });
  composer.appendChild(input);
  composer.appendChild(sendBtn);
  composerCard.appendChild(composer);
  content.appendChild(composerCard);

  await loadHistory(meeting.id);
}

async function loadHistory(meetingId) {
  const list = document.getElementById("chatMessages");
  let page;
  try {
    page = await api(`/api/v1/meetings/${meetingId}/conversation/messages`);
  } catch (e) {
    list.innerHTML = "";
    list.appendChild(el("div", "empty-note", "Couldn't load conversation: " + escapeHtml(e.message)));
    return;
  }
  list.innerHTML = "";
  if (!page.items.length) {
    list.appendChild(el("div", "empty-note", "No messages yet - ask a question or use a quick action above."));
    return;
  }
  page.items.forEach((message) => list.appendChild(renderMessage(meetingId, message)));
  list.scrollTop = list.scrollHeight;
}

function renderMessage(meetingId, message) {
  const isAgent = message.role === "AGENT";
  const row = el("div", "msg " + (isAgent ? "msg-agent" : "msg-assistant"));
  const icon = el("div", "msg-icon", isAgent ? "\u{1F464}" : "\u{1F916}");
  const bodyWrap = el("div");
  const body = el("div", "msg-body", isAgent ? escapeHtml(message.content) : renderMarkup(message.content));
  bodyWrap.appendChild(body);

  if (!isAgent && message.sources && message.sources.length) {
    const sources = el("div", "msg-sources");
    message.sources.forEach((source) => {
      const meta = SOURCE_KIND_META[source.sourceType] || { icon: "\u{1F4CE}", label: source.sourceType };
      const chip = el("div", "source-chip", `${meta.icon} <span class="k">${escapeHtml(meta.label)}</span> &middot; ${fmtDateTime(source.timestamp)}`);
      chip.addEventListener("click", () => openSourceModal(source));
      sources.appendChild(chip);
    });
    bodyWrap.appendChild(sources);
  }

  if (!isAgent) {
    const saveAs = el("div", "save-as");
    const select = document.createElement("select");
    Object.keys(DOCUMENT_KIND_LABEL).forEach((kind) => {
      const opt = document.createElement("option");
      opt.value = kind;
      opt.textContent = DOCUMENT_KIND_LABEL[kind];
      select.appendChild(opt);
    });
    const saveBtn = el("button", "btn btn-ghost btn-sm", "Save as document &rarr;");
    saveBtn.addEventListener("click", async () => {
      try {
        const doc = await api(
          `/api/v1/meetings/${meetingId}/conversation/messages/${message.id}/save-as-document`,
          "POST",
          { kind: select.value }
        );
        location.hash = `#/brief/${doc.id}`;
      } catch (e) {
        toast("Couldn't save as document: " + e.message, true);
      }
    });
    saveAs.appendChild(select);
    saveAs.appendChild(saveBtn);
    bodyWrap.appendChild(saveAs);
  }

  row.appendChild(icon);
  row.appendChild(bodyWrap);
  return row;
}

async function sendMessage(meetingId, content) {
  const list = document.getElementById("chatMessages");
  const pending = el("div", "empty-note", "Thinking...");
  list.appendChild(pending);
  list.scrollTop = list.scrollHeight;
  try {
    await api(`/api/v1/meetings/${meetingId}/conversation/messages`, "POST", { content });
  } catch (e) {
    toast("Couldn't send message: " + e.message, true);
  }
  await loadHistory(meetingId);
}

// ---------------------------------------------------------------- brief (document) view

async function renderBrief(documentId) {
  setActiveNav("chat");
  const content = document.getElementById("content");
  content.innerHTML = "";

  let doc, sources;
  try {
    [doc, sources] = await Promise.all([
      api(`/api/v1/documents/${documentId}`),
      api(`/api/v1/documents/${documentId}/sources`),
    ]);
  } catch (e) {
    content.appendChild(el("div", "empty-note", "Couldn't load document: " + escapeHtml(e.message)));
    return;
  }

  setBreadcrumb(`Meeting Prep &rsaquo; Chat &rsaquo; <b>${escapeHtml(DOCUMENT_KIND_LABEL[doc.kind] || doc.kind)}</b>`);

  const statusMeta = DOCUMENT_STATUS_META[doc.status] || DOCUMENT_STATUS_META.NOT_GENERATED;
  const layout = el("div", "doc-layout");

  const mainCol = el("div", "card");
  const header = el("div", "doc-header");
  header.style.padding = "16px 20px 0";
  header.innerHTML = `
    <div>
      <h1>${escapeHtml(DOCUMENT_KIND_LABEL[doc.kind] || doc.kind)}</h1>
      <span class="pill ${statusMeta.pill}"><span class="dot"></span>${escapeHtml(statusMeta.label)}</span>
      <span class="meeting-meta">v${doc.version}</span>
    </div>
    <div class="doc-actions"></div>
  `;
  const actions = header.querySelector(".doc-actions");

  const bodyHost = el("div", "doc-body", renderMarkup(doc.body, "h2"));

  const editBtn = el("button", "btn btn-secondary btn-sm", "Edit");
  editBtn.addEventListener("click", () => {
    bodyHost.innerHTML = "";
    const textarea = document.createElement("textarea");
    textarea.value = doc.body;
    const saveRow = el("div", "top-actions");
    saveRow.style.marginTop = "10px";
    const saveBtn = el("button", "btn btn-primary btn-sm", "Save");
    const cancelBtn = el("button", "btn btn-ghost btn-sm", "Cancel");
    saveBtn.addEventListener("click", async () => {
      try {
        const updated = await api(`/api/v1/documents/${documentId}`, "PATCH", { body: textarea.value });
        doc = updated;
        bodyHost.innerHTML = renderMarkup(doc.body, "h2");
      } catch (e) {
        toast("Couldn't save edit: " + e.message, true);
      }
    });
    cancelBtn.addEventListener("click", () => (bodyHost.innerHTML = renderMarkup(doc.body, "h2")));
    saveRow.appendChild(saveBtn);
    saveRow.appendChild(cancelBtn);
    bodyHost.appendChild(textarea);
    bodyHost.appendChild(saveRow);
  });

  const regenBtn = el("button", "btn btn-secondary btn-sm", "Regenerate");
  regenBtn.addEventListener("click", async () => {
    try {
      doc = await api(`/api/v1/documents/${documentId}/regenerate`, "POST");
      bodyHost.innerHTML = renderMarkup(doc.body, "h2");
      toast("Regenerated.");
    } catch (e) {
      toast("Couldn't regenerate: " + e.message, true);
    }
  });

  const approveBtn = el("button", "btn btn-secondary btn-sm", "Approve");
  approveBtn.addEventListener("click", async () => {
    try {
      doc = await api(`/api/v1/documents/${documentId}/approve`, "POST");
      location.reload();
    } catch (e) {
      toast("Couldn't approve: " + e.message, true);
    }
  });

  const pdfBtn = el("button", "btn btn-secondary btn-sm", "Download PDF");
  pdfBtn.addEventListener("click", async () => {
    try {
      const blob = await apiBlob(`/api/v1/documents/${documentId}/export.pdf`);
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = "meeting-brief.pdf";
      a.click();
      URL.revokeObjectURL(url);
    } catch (e) {
      toast("Couldn't download PDF: " + e.message, true);
    }
  });

  const docsBtn = el("button", "btn btn-secondary btn-sm", "Save to Google Docs");
  docsBtn.addEventListener("click", async () => {
    try {
      const exported = await api(`/api/v1/documents/${documentId}/export/google-docs`, "POST");
      // A link rather than window.open: popups opened after an await are often blocked.
      const link = el("a", "btn btn-secondary btn-sm", "Open Google Doc");
      link.href = exported.url;
      link.target = "_blank";
      link.rel = "noopener";
      docsBtn.replaceWith(link);
      toast("Copied to a Google Doc. Nothing has been sent to the client.");
    } catch (e) {
      // The server's message says whether the connector is off (501) or Google failed (502).
      toast(e.message, true);
    }
  });

  [editBtn, regenBtn, approveBtn, pdfBtn, docsBtn].forEach((b) => actions.appendChild(b));

  mainCol.appendChild(header);
  mainCol.appendChild(bodyHost);

  const sourcesPanel = el("div", "card sources-panel");
  sourcesPanel.innerHTML = "<h3>Sources used</h3>";
  if (!sources.items.length) {
    sourcesPanel.appendChild(el("div", "empty-note", "No sources cited."));
  }
  sources.items.forEach((source) => {
    const meta = SOURCE_KIND_META[source.sourceKind] || { icon: "\u{1F4CE}", label: source.sourceKind };
    const row = el("div", "source-row", `<span>${meta.icon} ${escapeHtml(meta.label)}</span><span>&#8599;</span>`);
    row.addEventListener("click", () => openSourceModal(source));
    sourcesPanel.appendChild(row);
  });

  layout.appendChild(mainCol);
  layout.appendChild(sourcesPanel);
  content.appendChild(layout);
}

// ---------------------------------------------------------------- connectors view

async function renderConnectors() {
  setActiveNav("connectors");
  setBreadcrumb("Settings &rsaquo; <b>Connectors</b>");
  const content = document.getElementById("content");
  content.innerHTML = "";
  content.appendChild(el("h1", "meeting-title", "Connectors"));
  content.appendChild(el("div", "meeting-meta", "Connect accounts the meeting copilot can retrieve context from."));

  let status;
  try {
    status = await api("/api/v1/connectors");
  } catch (e) {
    content.appendChild(el("div", "empty-note", "Couldn't load connector status: " + escapeHtml(e.message)));
    return;
  }

  const card = el("div", "card");
  card.style.marginTop = "16px";
  const rows = [
    { icon: CONNECTOR_ICON_SVG.gmail, name: "Gmail", desc: "Read your emails for meeting context.", enabled: status.gmailEnabled },
    { icon: CONNECTOR_ICON_SVG.googleCalendar, name: "Google Calendar", desc: "Read your meetings and events.", enabled: status.calendarEnabled },
    { icon: CONNECTOR_ICON_SVG.zoom, name: "Zoom", desc: "Read meeting summaries (not available in this build).", enabled: null },
    { icon: CONNECTOR_ICON_SVG.googleDrive, name: "Google Drive", desc: "Access client documents (not available in this build).", enabled: null },
  ];
  rows.forEach((r) => {
    const row = el("div", "connector-row");
    let pillHtml;
    if (r.enabled === null) {
      pillHtml = `<span class="pill pill-neutral"><span class="dot"></span>Not available</span>`;
    } else if (r.enabled) {
      pillHtml = `<span class="pill pill-ok"><span class="dot"></span>Connected</span>`;
    } else {
      pillHtml = `<span class="pill pill-neutral"><span class="dot"></span>Not connected</span>`;
    }
    row.innerHTML = `
      <div class="connector-left">
        <div class="connector-icon">${r.icon}</div>
        <div>
          <div class="connector-name">${escapeHtml(r.name)}</div>
          <div class="connector-desc">${escapeHtml(r.desc)}</div>
        </div>
      </div>
      <div class="top-actions">${pillHtml}<button class="btn btn-secondary btn-sm" disabled title="Set the matching CRM_COPILOT_* OAuth values in .env and restart">Connect</button></div>
    `;
    card.appendChild(row);
  });
  content.appendChild(card);
}

// ---------------------------------------------------------------- router

function route() {
  const hash = location.hash || "#/chat";
  const briefMatch = hash.match(/^#\/brief\/([^/]+)$/);
  if (briefMatch) {
    renderBrief(briefMatch[1]);
  } else if (hash === "#/connectors") {
    renderConnectors();
  } else {
    renderChat();
  }
}

window.addEventListener("hashchange", route);
route();

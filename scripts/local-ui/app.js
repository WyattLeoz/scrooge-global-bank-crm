const state = {sessions: [], active: -1, operations: [], machines: [], selected: null, filter: 'all', surface: 'public', ids: {}, signIns: 0};
const $ = selector => document.querySelector(selector);
const escapeHtml = value => String(value ?? '').replace(/[&<>"']/g, char => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[char]));
const labels = {user: 'User Management', client: 'Client Management', account: 'Account Management'};
const roleLabels = {root: 'Root Admin', admin: 'Admin', agent: 'Agent', invited: 'Invited'};
// Response fields remembered for later path parameters of the same name.
const ID_KEYS = ['userId', 'clientId', 'accountId', 'transitionId', 'requestId', 'reservationId', 'eventId'];
const surfaces = {
  public: {kicker: 'PUBLIC API WORKBENCH', title: 'Every operation,<br><em>in one place.</em>', intro: 'Choose a route, enter its path values and request body, and send it as the selected session. Responses come from the running service.'},
  internal: {kicker: 'MACHINE-ONLY CONTRACTS', title: 'Service to service,<br><em>made visible.</em>', intro: 'These routes are called by the services themselves. Requests use a local machine client credential; change the scope or secret, or send a human session, to test refusals.'},
};

function showView(name) {
  const view = name === 'internal' ? 'operations' : name;
  if (name === 'operations' || name === 'internal') setSurface(name === 'internal' ? 'internal' : 'public');
  document.querySelectorAll('.view').forEach(el => el.classList.toggle('active', el.id === view));
  document.querySelectorAll('.nav-link').forEach(el => el.classList.toggle('active', el.dataset.view === name));
  $('#view-name').textContent = (name === 'internal' ? 'internal contracts' : name).toUpperCase();
  if (name === 'inbox') loadInbox();
}

function setSurface(surface) {
  if (state.surface !== surface) { state.selected = null; $('#request-form').hidden = true; $('#operation-title').textContent = 'Ready when you are.'; $('#operation-service').textContent = 'SELECT AN OPERATION'; $('#operation-description').textContent = 'Choose an operation from the list to build a request.'; $('#response-output').textContent = 'Select an operation to begin.'; $('#response-status').textContent = ''; }
  state.surface = surface;
  $('#workbench-kicker').textContent = surfaces[surface].kicker;
  $('#workbench-title').innerHTML = surfaces[surface].title;
  $('#workbench-intro').textContent = surfaces[surface].intro;
  renderOperations();
}

function decodeClaims(token) {
  try { return JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/'))); } catch { return {}; }
}

const activeSession = () => state.sessions[state.active];

async function signIn(role) {
  const invitedId = $('#invited-id').value.trim();
  if (role === 'invited' && !invitedId) {
    $('#invited-id').hidden = false;
    await loadPendingUsers();
    $('#invited-id').focus();
    note('Pick a pending user (or paste a user ID), then press ↻.');
    return;
  }
  const url = role === 'invited' ? `/lab/token?userId=${encodeURIComponent(invitedId)}` : `/lab/token?role=${encodeURIComponent(role)}`;
  const response = await fetch(url);
  const data = await response.json();
  if (!response.ok) throw new Error(data.error || 'Cannot start local session');
  const claims = decodeClaims(data.access_token);
  state.signIns += 1;
  const time = new Date(claims.auth_time * 1000).toLocaleTimeString('en-SG', {hour12: false});
  state.sessions.push({role, userId: data.userId, token: data.access_token, claims, label: `${roleLabels[role]} #${state.signIns} · ${time}`});
  activate(state.sessions.length - 1);
  note(`Signed in as ${roleLabels[role]}: new session ${claims.origin_jti.slice(0, 8)}…`);
}

function activate(index) {
  state.active = index;
  const session = activeSession();
  $('#role').value = session.role;
  $('#invited-id').hidden = session.role !== 'invited';
  if (session.role === 'invited') $('#invited-id').value = session.userId;
  renderSessions();
}

function renderSessions() {
  $('#session-chips').innerHTML = state.sessions.map((session, index) => `<span class="session-chip ${index === state.active ? 'active' : ''}"><button type="button" data-session="${index}" title="Use this session">${escapeHtml(session.label)}</button><button type="button" class="forget" data-forget="${index}" title="Forget this session" aria-label="Forget ${escapeHtml(session.label)}">×</button></span>`).join('') || '<span class="hint">No session yet</span>';
  document.querySelectorAll('[data-session]').forEach(button => button.onclick = () => { activate(Number(button.dataset.session)); note(`Now sending as ${activeSession().label}.`); });
  document.querySelectorAll('[data-forget]').forEach(button => button.onclick = () => forget(Number(button.dataset.forget)));
  const session = activeSession();
  $('#session-claims').innerHTML = session ? `<span title="subject">sub <code>${escapeHtml(session.claims.sub)}</code></span><span title="session family">origin_jti <code>${escapeHtml(session.claims.origin_jti)}</code></span><span title="authentication time">auth_time <code>${escapeHtml(new Date(session.claims.auth_time * 1000).toISOString())}</code></span>` : '';
  $('#credential-setup').hidden = !session;
}

function forget(index) {
  state.sessions.splice(index, 1);
  if (state.active >= state.sessions.length) state.active = state.sessions.length - 1;
  else if (index < state.active) state.active -= 1;
  renderSessions();
}

function note(text) { $('#session-note').textContent = text; }

async function loadPendingUsers() {
  try {
    const users = await (await fetch('/lab/pending-users')).json();
    $('#pending-users').innerHTML = (Array.isArray(users) ? users : []).map(user => `<option value="${escapeHtml(user.id)}">${escapeHtml(user.email)} · ${escapeHtml(user.role)}</option>`).join('');
  } catch { /* the field still accepts a pasted ID */ }
}

async function completeCredentialSetup() {
  const session = activeSession();
  const response = await fetch(`/lab/users/${encodeURIComponent(session.userId)}/credential-setup`, {method: 'POST'});
  const data = await response.json();
  note(response.ok ? `Password and authenticator marked as set up for ${session.label}. Sign in again (↻) if the next step needs a newer authentication.` : `Setup failed (${response.status}): ${JSON.stringify(data)}`);
}

async function loadStatus() {
  const status = await (await fetch('/lab/status')).json();
  $('#service-status').innerHTML = Object.entries(labels).map(([key, label]) => {
    const value = status[key];
    const badge = value === 'up' ? '<span class="badge">ONLINE</span>' : value === 'starting' ? '<span class="badge starting">STARTING</span>' : '<span class="badge down">OFFLINE</span>';
    const action = value === 'down' ? `<button class="quiet-button" data-start="${key}">Start ↗</button>` : `<button class="quiet-button danger" data-stop="${key}">Stop ◼</button>`;
    return `<article class="status-card"><div class="top"><h3>${label}</h3>${badge}</div><p>${key === 'user' ? 'Sessions, users & shared audit' : key === 'client' ? 'Profiles, verification & lifecycle' : 'Bank account records & lifecycle'}</p><div class="card-actions">${action}</div></article>`;
  }).join('');
  document.querySelectorAll('[data-stop]').forEach(button => button.onclick = () => controlService(button.dataset.stop, 'stop', button));
  document.querySelectorAll('[data-start]').forEach(button => button.onclick = () => controlService(button.dataset.start, 'start', button));
  if (Object.values(status).includes('starting')) setTimeout(loadStatus, 2000);
}

async function controlService(name, action, button) {
  button.disabled = true;
  button.textContent = action === 'stop' ? 'Stopping…' : 'Starting…';
  await fetch(`/lab/services/${name}/${action}`, {method: 'POST'});
  await loadStatus();
}

function renderOperations() {
  const query = $('#operation-search').value.trim().toLowerCase();
  const internal = state.surface === 'internal';
  const visible = state.operations.filter(op => op.internal === internal && (state.filter === 'all' || op.service === state.filter) && (`${op.name} ${op.path} ${op.method}`).toLowerCase().includes(query));
  $('#operation-count').textContent = `(${visible.length})`;
  $('#operation-items').innerHTML = visible.map(op => `<button class="operation-item ${state.selected === op ? 'selected' : ''}" data-index="${state.operations.indexOf(op)}"><span class="method ${op.method}">${op.method} · ${escapeHtml(op.service.toUpperCase())}</span><strong>${escapeHtml(op.name)}</strong><small>${escapeHtml(op.path)}</small></button>`).join('') || '<p style="padding:20px;color:#65717c">No matching operations.</p>';
  document.querySelectorAll('.operation-item').forEach(button => button.onclick = () => selectOperation(state.operations[Number(button.dataset.index)]));
}

function field(param, location, value, options) {
  const id = `${location}-${param}`;
  const control = options
    ? `<select id="${escapeHtml(id)}" data-${location}="${escapeHtml(param)}"><option value="">(any)</option>${options.map(option => `<option>${escapeHtml(option)}</option>`).join('')}</select>`
    : `<input id="${escapeHtml(id)}" data-${location}="${escapeHtml(param)}" value="${escapeHtml(value ?? '')}" ${location === 'param' ? 'required' : ''} placeholder="${location === 'param' ? 'Enter' : 'Optional'} ${escapeHtml(param)}">`;
  return `<div class="path-field"><label for="${escapeHtml(id)}">${escapeHtml(param)} <span class="hint">${location === 'param' ? 'path' : location}</span></label>${control}</div>`;
}

function selectOperation(op) {
  state.selected = op;
  $('#operation-service').textContent = `${labels[op.service].toUpperCase()}${op.internal ? ' · MACHINE ONLY' : ''}`;
  $('#operation-title').textContent = op.name;
  $('#operation-description').textContent = op.description || 'Send this request to the running service.';
  $('#operation-method').textContent = op.method;
  $('#operation-method').className = `method ${op.method}`;
  $('#operation-path').textContent = op.path;
  $('#request-form').hidden = false;
  const params = [...op.path.matchAll(/\{([^}]+)\}/g)].map(match => match[1]);
  $('#path-fields').innerHTML = params.map(param => field(param, 'param', state.ids[param])).join('');
  $('#query-fields').innerHTML = op.parameters.filter(p => p.in === 'query').map(p => field(p.name, 'query', p.default, p.enum)).join('');
  $('#header-fields').innerHTML = op.parameters.filter(p => p.in === 'header').map(p => field(p.name, 'header', p.default)).join('');
  $('#request-body').value = op.example == null ? '' : JSON.stringify(op.example, null, 2);
  $('#request-key').value = crypto.randomUUID();
  $('#auth-mode').value = op.internal ? 'machine' : 'session';
  if (op.caller) {
    $('#machine-client').value = op.caller.clientId;
    $('#machine-scope').value = op.caller.scope;
  } else {
    $('#machine-scope').value = selectedMachine()?.scopes[0] ?? '';
  }
  $('#machine-secret').value = selectedMachine()?.secret ?? '';
  $('#use-claims').hidden = op.path !== '/internal/v1/authorization-checks';
  updateAuthControls();
  $('#response-status').textContent = '';
  $('#response-output').textContent = 'Ready to send.';
  renderOperations();
}

const selectedMachine = () => state.machines.find(machine => machine.clientId === $('#machine-client').value);

function updateAuthControls() {
  const mode = $('#auth-mode').value;
  const internal = state.selected?.internal;
  const machine = mode === 'machine' || (mode === 'tampered' && internal);
  ['#machine-client', '#machine-scope', '#machine-secret'].forEach(selector => { $(selector).hidden = !machine; });
  $('#auth-hint').textContent = {
    session: activeSession() ? `Sends ${activeSession().label}.` : 'Sign in first.',
    machine: 'Requests a client-credentials token from the local issuer, then sends it.',
    none: 'Sends no Authorization header.',
    tampered: `Sends ${internal ? 'a machine token' : 'the active session token'} with one signature character changed.`,
  }[mode];
}

async function machineToken() {
  const response = await fetch('/oauth2/token', {
    method: 'POST',
    headers: {'Authorization': `Basic ${btoa(`${$('#machine-client').value}:${$('#machine-secret').value}`)}`, 'Content-Type': 'application/x-www-form-urlencoded'},
    body: new URLSearchParams({grant_type: 'client_credentials', scope: $('#machine-scope').value.trim()}),
  });
  const data = await response.json();
  if (!response.ok) throw Object.assign(new Error('Token request refused'), {status: response.status, data});
  return data.access_token;
}

function tamper(token) {
  const index = token.length - 12;
  return token.slice(0, index) + (token[index] === 'A' ? 'B' : 'A') + token.slice(index + 1);
}

async function authorization() {
  const mode = $('#auth-mode').value;
  if (mode === 'none') return null;
  if (mode === 'machine') return machineToken();
  if (mode === 'tampered' && state.selected.internal) return tamper(await machineToken());
  const session = activeSession();
  if (!session) throw Object.assign(new Error('Sign in first: choose a role and press ↻.'), {status: 0});
  return mode === 'tampered' ? tamper(session.token) : session.token;
}

function buildRequest() {
  const op = state.selected;
  let path = op.path;
  document.querySelectorAll('[data-param]').forEach(input => { path = path.replace(`{${input.dataset.param}}`, encodeURIComponent(input.value.trim())); });
  const query = new URLSearchParams();
  document.querySelectorAll('[data-query]').forEach(input => { if (input.value.trim()) query.set(input.dataset.query, input.value.trim()); });
  const headers = {};
  document.querySelectorAll('[data-header]').forEach(input => { if (input.value.trim()) headers[input.dataset.header] = input.value.trim(); });
  if (!op.internal) headers['X-CRM-User-Initiated'] = 'true';
  const raw = $('#request-body').value.trim();
  if (raw) headers['Content-Type'] = 'application/json';
  if ($('#request-key').value.trim()) headers['Idempotency-Key'] = $('#request-key').value.trim();
  return {url: `/${op.service}${path}${query.size ? `?${query}` : ''}`, headers, raw};
}

function remember(value) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return;
  ID_KEYS.forEach(key => { if (typeof value[key] === 'string') state.ids[key] = value[key]; });
}

async function sendRequest(event) {
  event.preventDefault();
  const op = state.selected;
  if (!op) return;
  const {url, headers, raw} = buildRequest();
  if (raw) { try { JSON.parse(raw); } catch { $('#response-output').textContent = 'Request body must be valid JSON.'; return; } }
  document.querySelectorAll('[data-param]').forEach(input => { if (input.value.trim()) state.ids[input.dataset.param] = input.value.trim(); });
  $('#response-output').textContent = 'Sending…';
  try {
    const token = await authorization();
    if (token) headers['Authorization'] = `Bearer ${token}`;
  } catch (error) {
    $('#response-status').textContent = error.status ? `${error.status} TOKEN REQUEST REFUSED` : 'NOT SENT';
    $('#response-status').style.color = '#c04d4d';
    $('#response-output').textContent = error.data ? JSON.stringify(error.data, null, 2) : error.message;
    return;
  }
  try {
    const response = await fetch(url, {method: op.method, headers, body: raw || undefined});
    const body = await response.text();
    $('#response-status').textContent = `${response.status} ${response.statusText}`;
    $('#response-status').style.color = response.ok ? '#248066' : '#c04d4d';
    try { const json = JSON.parse(body); remember(json); $('#response-output').textContent = JSON.stringify(json, null, 2); }
    catch { $('#response-output').textContent = body || '(empty response)'; }
  } catch (error) {
    $('#response-status').textContent = 'NETWORK ERROR';
    $('#response-output').textContent = String(error);
  }
}

function fillClaims() {
  const session = activeSession();
  if (!session) { note('Sign in first, then fill the body from that session.'); return; }
  $('#request-body').value = JSON.stringify({subject: session.claims.sub, originJti: session.claims.origin_jti,
    authTime: new Date(session.claims.auth_time * 1000).toISOString().replace('.000Z', 'Z'), activityEligible: true, userInitiated: true}, null, 2);
}

function copyCurl() {
  const op = state.selected;
  if (!op) return;
  const {url, headers, raw} = buildRequest();
  const quote = value => `'${String(value).replaceAll("'", "'\\''")}'`;
  const mode = $('#auth-mode').value;
  const args = [`curl -i -X ${op.method}`, quote(`http://localhost:9090${url}`)];
  if (mode !== 'none') args.push('-H "Authorization: Bearer $TOKEN"');
  Object.entries(headers).forEach(([name, value]) => args.push(`-H ${quote(`${name}: ${value}`)}`));
  if (raw) args.push(`--data ${quote(raw)}`);
  const source = mode === 'machine' ? 'the local /oauth2/token client-credentials grant' : '/lab/token';
  navigator.clipboard.writeText(args.join(' ')).then(() => { $('#response-output').textContent = `cURL command copied. Set TOKEN from ${source} before running it.`; }).catch(() => { $('#response-output').textContent = args.join(' '); });
}

async function loadInbox() {
  $('#inbox-items').innerHTML = '<p>Loading local delivery records…</p>';
  let token = '';
  try { token = (await (await fetch('/lab/token?role=root')).json()).access_token; } catch { /* shown per mailbox below */ }
  const results = await Promise.all(['user', 'client'].map(async service => {
    try {
      const response = await fetch(`/${service}/api/v1/local-test/mailbox`, {headers: {Authorization: `Bearer ${token}`, 'X-CRM-User-Initiated': 'true'}});
      return {service, status: response.status, data: await response.json()};
    } catch (error) { return {service, status: 503, data: String(error)}; }
  }));
  $('#inbox-items').innerHTML = results.map(({service, status, data}) => `<article class="inbox-card"><span class="source">${escapeHtml(labels[service].toUpperCase())}</span><h3>${status === 200 ? `${Array.isArray(data) ? data.length : 0} local messages` : `Unavailable · ${status}`}</h3><p>${status === 200 ? 'Most recent deliveries and codes' : 'Check service status on the Overview.'}</p><pre>${escapeHtml(JSON.stringify(data, null, 2))}</pre></article>`).join('');
}

async function init() {
  $('#clock').textContent = new Intl.DateTimeFormat('en-SG', {dateStyle:'medium', timeStyle:'short'}).format(new Date());
  document.querySelectorAll('.nav-link').forEach(button => button.onclick = () => showView(button.dataset.view));
  document.querySelectorAll('.jump').forEach(button => button.onclick = () => { state.filter = button.dataset.service; document.querySelectorAll('.filter').forEach(el => el.classList.toggle('active', el.dataset.filter === state.filter)); showView('operations'); });
  document.querySelectorAll('.filter').forEach(button => button.onclick = () => { state.filter = button.dataset.filter; document.querySelectorAll('.filter').forEach(el => el.classList.toggle('active', el === button)); renderOperations(); });
  $('#operation-search').oninput = renderOperations;
  $('#role').onchange = () => { const role = $('#role').value; $('#invited-id').hidden = role !== 'invited'; if (role === 'invited') $('#invited-id').value = ''; signIn(role).catch(error => note(error.message)); };
  $('#invited-id').onchange = () => signIn('invited').catch(error => note(error.message));
  $('#refresh-token').onclick = () => signIn($('#role').value).catch(error => note(error.message));
  $('#credential-setup').onclick = () => completeCredentialSetup().catch(error => note(error.message));
  $('#refresh-status').onclick = loadStatus;
  $('#refresh-inbox').onclick = loadInbox;
  $('#start-journey').onclick = () => showView('operations');
  $('#request-form').onsubmit = sendRequest;
  $('#copy-curl').onclick = copyCurl;
  $('#new-key').onclick = () => { $('#request-key').value = crypto.randomUUID(); };
  $('#use-claims').onclick = fillClaims;
  $('#auth-mode').onchange = updateAuthControls;
  $('#machine-client').onchange = () => { const machine = selectedMachine(); $('#machine-secret').value = machine?.secret ?? ''; $('#machine-scope').value = machine?.scopes[0] ?? ''; };
  state.machines = await (await fetch('/lab/machines')).json();
  $('#machine-client').innerHTML = state.machines.map(machine => `<option value="${escapeHtml(machine.clientId)}">${escapeHtml(machine.clientId)}</option>`).join('');
  await signIn('root');
  state.operations = await (await fetch('/lab/operations')).json();
  renderOperations();
  await loadStatus();
}
init().catch(error => { $('#service-status').textContent = `Local studio could not load: ${error}`; });

/** Opt-in interactive StageDGatewayIT only. Real business services; synthetic identities.
 * No arbitrary target URLs, shared databases, saved tokens or production application changes.
 */
import { createServer } from 'vite';
import { mkdir, writeFile } from 'node:fs/promises';
import { randomUUID } from 'node:crypto';

function local(name) {
  const value = process.env[name];
  const url = new URL(value);
  if (url.protocol !== 'http:' || url.hostname !== '127.0.0.1' || url.pathname !== '/') throw new Error(`Invalid isolated ${name}`);
  return url.origin;
}
const identity = local('STAGE_D_IDENTITY'), source = local('STAGE_D_SOURCE'), outreach = local('STAGE_D_OUTREACH');
const key = process.env.STAGE_D_KEY;
const clients = process.env.STAGE_D_CLIENTS?.split(',');
const agents = process.env.STAGE_D_AGENTS?.split(',');
if (!key || clients?.length !== 2 || agents?.length !== 3 || [...clients, ...agents].some(v => !/^[a-f0-9-]{36}$/.test(v))) throw new Error('Run only through StageDGatewayIT');
const [maya, ben, nadia] = agents;
const prefix = `/__fixture/${randomUUID()}`;
const directory = new URL('../../services/engagement-outreach/target/stage-d-manual/', import.meta.url);
const control = async (action, body = {}) => {
  const response = await fetch(`${identity}/fixture/${action}`, {
    method: 'POST', headers: { 'X-Fixture-Key': key, 'Content-Type': 'application/json' }, body: JSON.stringify(body),
    signal: AbortSignal.timeout(45000),
  });
  if (!response.ok) throw new Error(`Isolated fixture ${action}: HTTP ${response.status}`);
  return response.json();
};
async function api(subject, path, method = 'GET', body, expected = 200) {
  const { accessToken } = await control('token', { subject });
  const response = await fetch(`${outreach}/api/v1/outreach${path}`, {
    method, headers: { Authorization: `Bearer ${accessToken}`, 'Content-Type': 'application/json', 'Idempotency-Key': randomUUID(), 'X-CRM-User-Initiated': 'true' },
    body: body === undefined ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(10000),
  });
  if (response.status !== expected) throw new Error(`Isolated business API ${method} ${path}: HTTP ${response.status}`);
  return response.json();
}
// Seed a real campaign via its ordinary API, so Maya's queue is ready before handing over.
const campaign = await api(nadia, '/campaigns', 'POST', {
  name: 'Manual synthetic lifecycle', description: 'Disposable local manual-testing campaign', kind: 'LIFECYCLE', product: null,
  startDate: new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Singapore' }).format(new Date()), endDate: null,
  attemptCap: 3, criteria: { all: [{ field: 'ageYears', op: 'between', value: [0, 120] }] }, productFit: [], controlShare: null,
}, 201);
await api(nadia, `/campaigns/${campaign.campaignId}/activate`, 'POST');
if ((await api(maya, '/queue')).items.length !== 2) throw new Error('Initial real-service queue must contain two seeded clients');

// Every configured proxy points at this fixture, including unsupported adjacent workspaces.
// Browsing another screen must never fall back to an existing developer service on 808x.
Object.assign(process.env, {
  VITE_API_MODE: 'gateway', USER_MANAGEMENT_URL: identity, CLIENT_MANAGEMENT_URL: source, OUTREACH_MANAGEMENT_URL: outreach,
  ACCOUNT_MANAGEMENT_URL: source, CLIENT_REQUEST_URL: identity, MEETING_COPILOT_URL: identity, DOCUMENT_ANALYSIS_URL: identity,
});
const metadata = {
  boundary: 'LOCAL DISPOSABLE FIXTURE: real Client Management and Outreach; identity/session/User Management decisions are stand-ins; shared audit delivery is OFF.',
  clients: [{ id: clients[0], name: 'StageD Reassigned' }, { id: clients[1], name: 'StageD Deleted' }],
  identities: [{ id: maya, name: 'Maya Synthetic', role: 'AGENT' }, { id: ben, name: 'Ben Synthetic', role: 'AGENT' }, { id: nadia, name: 'Nadia Synthetic', role: 'ADMIN' }],
  campaignId: campaign.campaignId,
};
let origin, vite, busy = false, stopping = false;
function reply(res, status, data, type = 'application/json') {
  res.writeHead(status, { 'Content-Type': type, 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer' });
  res.end(type === 'application/json' ? JSON.stringify(data) : data);
}
async function stop() {
  if (stopping) return;
  stopping = true;
  await writeFile(new URL('connection.json', directory), JSON.stringify({ ...metadata, origin, portal: `${origin}${prefix}`, running: false }, null, 2));
  await vite.close();
  console.log('MANUAL FIXTURE STOPPED: returning to JUnit to clean up only owned applications/databases.');
}
function portal() {
  return `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Feature 6 local fixture controls</title><style>body{font:16px system-ui;max-width:950px;margin:32px auto;padding:0 20px;color:#172333}button,a{margin:5px}button{padding:10px;cursor:pointer}section{border-top:1px solid #ccc;padding:16px 0}pre{white-space:pre-wrap;overflow-wrap:anywhere;background:#f3f5f7;padding:14px}#result{min-height:30px}strong{color:#9b3400}</style>
<h1>Feature 6 — local fixture controls</h1><p><strong>${metadata.boundary}</strong></p>
<p>No password or MFA code. Select a synthetic identity below to enter the real gateway app. Tokens last one hour; return here to renew or switch. A hard navigation clears the app query cache. Keep separate browser tabs for roles if useful.</p>
<section><h2>Enter / switch identity</h2>${metadata.identities.map(p => `<button data-persona="${p.id}">${p.name} · ${p.role}</button>`).join('')}
<button id="signout">Clear this tab’s fixture sign-in</button></section>
<section><h2>Scenario controls</h2><p>These affect only the two disposable seeded clients. Controls do not change your selected role. Reassignment/deletion affect live writes first; click Sync next to publish read access changes. Refresh the app afterwards.</p>
<button data-action="sync">Sync snapshot now</button><button data-action="ben">Reassign StageD Reassigned → Ben</button><button data-action="maya">Reassign StageD Reassigned → Maya</button>
<button data-action="delete">Soft-delete StageD Deleted</button><button data-action="stale">Simulate stale facts (2 hours)</button><button data-action="recover">Recover with fresh snapshot</button><button data-action="status">Refresh fixture status</button>
<p>Soft deletion cannot be undone. No reset button is provided; a new fixture run creates new databases. Sync/recovery retain your contacts, closures and history. Background sync stays off, so a publication naturally becomes stale after an hour.</p></section>
<section><h2>Useful app routes (after selecting an identity)</h2><a href="/app/outreach">Agent queue</a> · <a href="/app/outreach/admin/campaigns">Admin campaigns</a> · <a href="/app/clients/${clients[0]}">Source client</a> · <a href="/app/outreach/clients/${clients[0]}">Outreach profile</a> · <a href="/app/outreach/admin/campaigns/${campaign.campaignId}">Seeded campaign editor</a></section>
<p id="result" role="status"></p><pre id="state">Loading fixture state…</pre>
<section><h2>Stop this fixture</h2><button data-action="stop">Stop only this setup and its disposable databases</button><p>Do not stop Docker or other services. Stopping discards this fixture’s data.</p></section>
<script>
const base=${JSON.stringify(prefix)};
const result=document.getElementById('result');
async function call(action,body={}){const r=await fetch(base+'/'+action,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});const data=await r.json();if(!r.ok)throw new Error(data.error||('HTTP '+r.status));return data;}
async function state(){document.getElementById('state').textContent=JSON.stringify(await call('status'),null,2);}
document.querySelectorAll('[data-persona]').forEach(b=>b.onclick=async()=>{try{const data=await call('session',{subject:b.dataset.persona});sessionStorage.removeItem('precision-ledger-credential-transition');sessionStorage.setItem('precision-ledger-tokens',JSON.stringify({accessToken:data.accessToken,expiresAt:Date.now()+3600000}));location.assign(data.role==='ADMIN'?'/app/outreach/admin/campaigns':'/app/outreach');}catch(e){result.textContent=e.message;}});
document.getElementById('signout').onclick=()=>{sessionStorage.removeItem('precision-ledger-tokens');sessionStorage.removeItem('precision-ledger-credential-transition');result.textContent='This tab is signed out. Choose an identity to sign in again.';};
document.querySelectorAll('[data-action]').forEach(b=>b.onclick=async()=>{const action=b.dataset.action;if(['delete','stop'].includes(action)&&!confirm(action==='delete'?'Soft-delete only the synthetic StageD Deleted client? This cannot be undone.':'Stop this fixture and discard its two disposable databases?'))return;try{b.disabled=true;result.textContent='Working…';const data=await call(action);result.textContent=action==='stop'?'Stopped. Fixture databases are being cleaned up.':JSON.stringify(data);if(action!=='stop')await state();}catch(e){result.textContent=e.message;}finally{b.disabled=false;}});
state().catch(e=>result.textContent=e.message);
</script></html>`;
}
vite = await createServer({
  server: { host: '127.0.0.1', port: 0, strictPort: true },
  plugins: [{
    name: 'isolated-manual-fixture',
    transformIndexHtml() { return [{ tag: 'div', attrs: { style: 'position:fixed;bottom:0;left:0;right:0;z-index:99999;background:#fff2cf;color:#4b3100;padding:5px;text-align:center;font:12px system-ui' }, children: `LOCAL FIXTURE · synthetic identity · real business APIs · audit delivery OFF · <a href="${prefix}" style="text-decoration:underline">Role switch & controls</a>`, injectTo: 'body' }]; },
    configureServer(server) {
      server.middlewares.use(async (req, res, next) => {
        const path = new URL(req.url, 'http://127.0.0.1').pathname;
        if (path === '/runtime-config.json') return reply(res, 200, { environment: 'manual-local-identity-stand-in', apiBaseUrl: '/api', cognitoDomain: '' });
        if (path === prefix && req.method === 'GET') return reply(res, 200, portal(), 'text/html; charset=utf-8');
        if (!path.startsWith('/__fixture/')) return next();
        if (!path.startsWith(prefix+'/') || req.method !== 'POST' || req.headers.origin !== origin || req.headers['content-type'] !== 'application/json') return reply(res, 403, { error: 'Use the same-origin local fixture controls page.' });
        if (busy) return reply(res, 409, { error: 'Another fixture action is running.' });
        busy = true;
        try {
          let raw = '';
          for await (const chunk of req) { raw += chunk; if (raw.length > 4096) throw new Error('Fixture request too large'); }
          const body = JSON.parse(raw || '{}');
          const action = path.slice(prefix.length+1);
          let data;
          switch (action) {
            case 'session': {
              const person = metadata.identities.find(p=>p.id===body.subject);
              if (!person) throw new Error('Choose a listed synthetic identity');
              data = { ...await control('token', { subject: person.id }), role: person.role }; break;
            }
            case 'status': data = { ...metadata, ...await control('status') }; break;
            case 'sync': case 'recover': data = await control('sync'); break;
            case 'stale': data = await control('stale'); break;
            case 'ben': case 'maya': data = await control('reassign', { clientId: clients[0], owner: action==='ben'?ben:maya }); break;
            case 'delete': data = await control('delete', { clientId: clients[1] }); break;
            case 'stop': reply(res, 200, { stopped: true }); setTimeout(()=>void stop().catch(()=>{process.exitCode=1;}),250); return;
            default: return reply(res, 404, { error: 'Unknown local fixture action' });
          }
          reply(res, 200, data);
        } catch (error) { reply(res, 400, { error: error.message }); }
        finally { busy = false; }
      });
    },
  }],
});
await vite.listen();
origin = `http://127.0.0.1:${vite.httpServer.address().port}`;
await mkdir(directory, { recursive: true });
await writeFile(new URL('connection.json', directory), JSON.stringify({ ...metadata, origin, portal: `${origin}${prefix}`, running: true }, null, 2));
console.log(`MANUAL FIXTURE READY: ${origin}${prefix}`);
process.on('SIGINT', ()=>void stop());
process.on('SIGTERM', ()=>void stop());

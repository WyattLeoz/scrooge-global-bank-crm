// Drives the Local Studio UI through LOCAL_TEST_SCENARIOS.md and records each outcome.
import { chromium } from 'playwright';
import fs from 'node:fs';

const output = new URL('../../.local-crm/', import.meta.url);
fs.mkdirSync(output, {recursive: true});

const ROOT_ID = '00000000-0000-4000-8000-000000000001';
const ADMIN_ID = '00000000-0000-4000-8000-000000000002';
const AGENT_ID = '00000000-0000-4000-8000-000000000003';
const RANDOM = '11111111-1111-4111-8111-111111111111';
const n = Date.now().toString(36);
const only = process.argv[2] ? new Set(process.argv[2].split(',')) : null;

const browser = await chromium.launch({channel: 'chrome'});
const page = await browser.newPage({viewport: {width: 1440, height: 1000}});
const pageErrors = [];
page.on('pageerror', e => pageErrors.push(String(e)));
await page.goto('http://localhost:9090/');
await page.waitForSelector('.session-chip');
await page.waitForSelector('.status-card');

const results = [];
const sleep = ms => new Promise(r => setTimeout(r, ms));
function record(id, desc, expect, got, extra = '') {
  const ok = Array.isArray(expect) ? expect.includes(got) : expect === got;
  results.push({id, desc, expect, got, ok, extra});
  console.log(`${ok ? 'PASS' : 'FAIL'} ${id} ${desc} expect=${JSON.stringify(expect)} got=${JSON.stringify(got)} ${extra}`);
}

async function sessions() { return page.locator('.session-chip').count(); }
async function signIn(role, invitedId) {
  const before = await sessions();
  if (role === 'invited') {
    await page.selectOption('#role', 'invited');
    await page.fill('#invited-id', invitedId);
    await page.locator('#invited-id').dispatchEvent('change');
  } else {
    const current = await page.inputValue('#role');
    if (current !== role) await page.selectOption('#role', role); else await page.click('#refresh-token');
  }
  await page.waitForFunction(b => document.querySelectorAll('.session-chip').length > b, before);
  return (await sessions()) - 1;
}
async function useSession(index) { await page.click(`[data-session="${index}"]`); }

async function open(view, method, path) {
  await page.click(`.nav-link[data-view="${view}"]`);
  await page.click('.filter[data-filter="all"]');
  await page.fill('#operation-search', '');
  const index = await page.evaluate(([m, p]) => state.operations.findIndex(o => o.method === m && o.path === p), [method, path]);
  if (index < 0) throw new Error(`no operation ${method} ${path}`);
  await page.locator(`.operation-item[data-index="${index}"]`).click({force: true});
}

async function send(method, path, opts = {}) {
  const view = path.startsWith('/internal/') ? 'internal' : 'operations';
  if (!opts.resend) await open(view, method, path);
  for (const [k, v] of Object.entries(opts.params ?? {})) await page.fill(`[data-param="${k}"]`, v);
  for (const [k, v] of Object.entries(opts.query ?? {})) {
    const el = page.locator(`[data-query="${k}"]`);
    if (await el.evaluate(e => e.tagName) === 'SELECT') await el.selectOption(v); else await el.fill(v);
  }
  for (const [k, v] of Object.entries(opts.headers ?? {})) await page.fill(`[data-header="${k}"]`, v);
  if (opts.auth) await page.selectOption('#auth-mode', opts.auth);
  if (opts.machine) await page.selectOption('#machine-client', opts.machine);
  if (opts.scope !== undefined) await page.fill('#machine-scope', opts.scope);
  if (opts.secret !== undefined) await page.fill('#machine-secret', opts.secret);
  if (opts.claims) await page.click('#use-claims');
  if (opts.body !== undefined) await page.fill('#request-body', opts.body === null ? '' : JSON.stringify(opts.body));
  if (opts.key) await page.fill('#request-key', opts.key);
  await page.evaluate(() => { document.querySelector('#response-status').textContent = ''; });
  await page.click('#request-form button[type=submit]');
  await page.waitForFunction(() => document.querySelector('#response-status').textContent.trim() !== '', null, {timeout: 30000});
  const statusText = await page.textContent('#response-status');
  const output = await page.textContent('#response-output');
  let json = null;
  try { json = JSON.parse(output); } catch { /* not json */ }
  const status = /^\d+/.test(statusText) ? Number(statusText.match(/^\d+/)[0]) : statusText.trim();
  return {status, json, output};
}

async function inbox() {
  await page.click('.nav-link[data-view="inbox"]');
  await page.click('#refresh-inbox');
  await page.waitForFunction(() => document.querySelectorAll('.inbox-card pre').length === 2);
  const texts = await page.locator('.inbox-card pre').allTextContents();
  return {user: JSON.parse(texts[0]), client: JSON.parse(texts[1])};
}
async function waitMail(predicate, seconds = 20) {
  for (let i = 0; i < seconds; i++) {
    const box = await inbox();
    const hit = [...box.user, ...box.client].find(predicate);
    if (hit) return hit;
    await sleep(1000);
  }
  return null;
}
async function credentialSetup() {
  await page.click('#credential-setup');
  await page.waitForFunction(() => /marked as set up|failed/i.test(document.querySelector('#session-note').textContent), null, {timeout: 30000});
  return page.textContent('#session-note');
}
async function service(name, action) {
  await page.click('.nav-link[data-view="overview"]');
  await page.click(`[data-${action}="${name}"]`);
  const want = action === 'stop' ? 'OFFLINE' : 'ONLINE';
  const index = {user: 0, client: 1, account: 2}[name];
  await page.waitForFunction(([i, w]) => document.querySelectorAll('.status-card .badge')[i]?.textContent === w, [index, want], {timeout: 180000});
}
const letters = tag => tag.replace(/\d/g, d => 'abcdefghij'[d]);
const client = (tag, extra = {}) => ({firstName: `Ui${letters(tag)}`, lastName: 'Tester', dateOfBirth: '1990-01-15', gender: 'Female',
  email: `ui-${letters(tag)}-${n}@example.test`, phoneNumber: '+658' + String(Math.floor(Math.random() * 1e7)).padStart(7, '0'),
  address: '10 Marina Boulevard', city: 'Singapore', state: 'Singapore', country: 'Singapore', postalCode: '018983', ...extra});
const want = id => !only || only.has(id[0]);

// Sessions used throughout.
const S = {};
S.root = await signIn('root');
S.admin = await signIn('admin');
S.agent = await signIn('agent');
const as = async (who) => useSession(S[who]);

// ---------- A. Role access matrix
if (want('A')) {
  for (const [who, users, audit, clients] of [['root', 200, 200, 403], ['admin', 200, 200, 403], ['agent', 403, 403, 200]]) {
    await as(who);
    record('A1', `${who} GET /me`, 200, (await send('GET', '/api/v1/me')).status);
    record('A2', `${who} GET /users`, users, (await send('GET', '/api/v1/users')).status);
    record('A3', `${who} GET /audit-events`, audit, (await send('GET', '/api/v1/audit-events')).status);
    record('A4', `${who} GET /clients`, clients, (await send('GET', '/api/v1/clients')).status);
  }
  await as('admin');
  record('A5', 'admin GET account list for a client', [403, 404], (await send('GET', '/api/v1/clients/{clientId}/accounts', {params: {clientId: RANDOM}})).status);
  await as('agent');
  record('A6', 'no token GET /me', 401, (await send('GET', '/api/v1/me', {auth: 'none'})).status);
  record('A7', 'tampered token GET /me', 401, (await send('GET', '/api/v1/me', {auth: 'tampered'})).status);
  record('A8', 'human session on internal route', [401, 403], (await send('POST', '/internal/v1/client-access-decisions', {auth: 'session', body: {clientId: RANDOM, requestingActorId: AGENT_ID, legalEntityId: 'SG-LOCAL', action: 'READ_ACCOUNTS'}})).status);
}

// ---------- B. User administration
const inviteEmail = `ui.agent.${n}@scrooge.local`;
let invitedId = null;
if (want('B') || want('C')) {
  await as('root');
  record('B1', 'root invites Agent', 202, (await send('POST', '/api/v1/users', {body: {firstName: 'Ui', lastName: 'Agent', email: inviteEmail, role: 'AGENT'}})).status);
  const mail = await waitMail(m => m.recipient === inviteEmail && m.kind === 'INVITATION');
  record('B1b', 'invitation in local inbox', true, !!mail);
  record('B2', 'root invites Admin', 202, (await send('POST', '/api/v1/users', {body: {firstName: 'Ui', lastName: 'Admin', email: `ui.admin.${n}@scrooge.local`, role: 'ADMIN'}})).status);
  await as('admin');
  record('B3', 'admin invites Admin', 403, (await send('POST', '/api/v1/users', {body: {firstName: 'No', lastName: 'Admin', email: `no.admin.${n}@scrooge.local`, role: 'ADMIN'}})).status);
  await as('agent');
  record('B4', 'agent invites', 403, (await send('POST', '/api/v1/users', {body: {firstName: 'No', lastName: 'Agent', email: `no.agent.${n}@scrooge.local`, role: 'AGENT'}})).status);
  await as('root');
  record('B5', 'invite used email', 409, (await send('POST', '/api/v1/users', {body: {firstName: 'Dup', lastName: 'Agent', email: 'agent@scrooge.local', role: 'AGENT'}})).status);
  record('B6', 'invite bad email', 400, (await send('POST', '/api/v1/users', {body: {firstName: 'Bad', lastName: 'Email', email: 'not-an-email', role: 'AGENT'}})).status);
  const key = `ui-replay-${n}`;
  const replayBody = {firstName: 'Replay', lastName: 'Agent', email: `replay.${n}@scrooge.local`, role: 'AGENT'};
  const first = await send('POST', '/api/v1/users', {body: replayBody, key});
  const second = await send('POST', '/api/v1/users', {resend: true});
  record('B7', 'same key + body replays', true, first.status === 202 && second.status === 202 && JSON.stringify(first.json) === JSON.stringify(second.json), `${first.status}/${second.status}`);
  const changed = await send('POST', '/api/v1/users', {body: {...replayBody, firstName: 'Changed'}, key});
  record('B7b', 'same key + different body', [400, 409, 422], changed.status);
  const list = await send('GET', '/api/v1/users', {query: {size: '100'}});
  invitedId = list.json?.items?.find(u => u.email === inviteEmail)?.id;
  record('B8', 'invited user listed as PENDING', 'PENDING', list.json?.items?.find(u => u.email === inviteEmail)?.status);
  const pending = await page.evaluate(async () => (await (await fetch('/lab/pending-users')).json()).map(u => u.id));
  record('B8b', 'invited user offered in Invited-user picker', true, pending.includes(invitedId));
  await as('agent');
  record('B11', 'agent reads self', 200, (await send('GET', '/api/v1/users/{userId}', {params: {userId: AGENT_ID}})).status);
  record('B11b', 'agent reads admin', 403, (await send('GET', '/api/v1/users/{userId}', {params: {userId: ADMIN_ID}})).status);
  await as('admin');
  record('B12', 'admin reads unknown user', 404, (await send('GET', '/api/v1/users/{userId}', {params: {userId: RANDOM}})).status);
  record('B13', 'admin renames agent', 200, (await send('PATCH', '/api/v1/users/{userId}', {params: {userId: AGENT_ID}, body: {firstName: 'Renamed', lastName: 'Agent'}})).status);
  record('B14', 'PATCH with extra email field', 400, (await send('PATCH', '/api/v1/users/{userId}', {params: {userId: AGENT_ID}, body: {firstName: 'Demo', lastName: 'Agent', email: 'x@scrooge.local'}})).status);
  await as('agent');
  record('B15', 'agent renames admin', 403, (await send('PATCH', '/api/v1/users/{userId}', {params: {userId: ADMIN_ID}, body: {firstName: 'Hacked', lastName: 'Admin'}})).status);
  record('B16', 'agent renames self via /me', 200, (await send('PATCH', '/api/v1/me', {body: {firstName: 'Demo', lastName: 'Agent'}})).status);
  await as('admin');
  record('B17', 'resend invitation for pending', 202, (await send('POST', '/api/v1/users/{userId}/invitation-resends', {params: {userId: invitedId}})).status);
  record('B18', 'resend invitation for active', 409, (await send('POST', '/api/v1/users/{userId}/invitation-resends', {params: {userId: AGENT_ID}})).status);
  record('B10', 'admin deletes root', [403, 409], (await send('DELETE', '/api/v1/users/{userId}', {params: {userId: ROOT_ID}})).status);
  const doomed = `ui.doomed.${n}@scrooge.local`;
  await send('POST', '/api/v1/users', {body: {firstName: 'Doomed', lastName: 'Agent', email: doomed, role: 'AGENT'}});
  const doomedId = (await send('GET', '/api/v1/users', {query: {size: '100'}})).json?.items?.find(u => u.email === doomed)?.id;
  record('B9', 'admin deletes pending agent', 202, (await send('DELETE', '/api/v1/users/{userId}', {params: {userId: doomedId}})).status);
  const after = await send('GET', '/api/v1/users', {query: {size: '100'}});
  record('B9b', 'deleted user no longer listed', false, !!after.json?.items?.some(u => u.id === doomedId));
  record('B9c', 're-invite deleted email', 409, (await send('POST', '/api/v1/users', {body: {firstName: 'Doomed', lastName: 'Again', email: doomed, role: 'AGENT'}})).status);
}

// ---------- C. Onboarding
if (want('C') && invitedId) {
  await sleep(3000);
  S.invited = await signIn('invited', invitedId);
  record('C1', 'pending user GET /me', 403, (await send('GET', '/api/v1/me')).status);
  record('C2', 'onboarding before setup', 409, (await send('POST', '/api/v1/me/onboarding-completions')).status);
  record('C3', 'pending user password change', 403, (await send('POST', '/api/v1/me/password-changes', {body: {newPassword: 'LocalPass123!'}})).status);
  record('C4', 'mark password + authenticator set up', true, /marked as set up/.test(await credentialSetup()));
  record('C5', 'complete onboarding', 200, (await send('POST', '/api/v1/me/onboarding-completions')).status);
  S.agent2 = await signIn('invited', invitedId);
  const me = await send('GET', '/api/v1/me');
  record('C6', 'onboarded user is ACTIVE', 'ACTIVE', me.json?.status);
  record('C7', 'onboarded agent lists clients', 200, (await send('GET', '/api/v1/clients')).status);
}

// ---------- D. Sessions, disable, enable
if (want('D')) {
  S.unused = await signIn('agent');
  record('D1a', 'logout as the first request of a session', 204, (await send('POST', '/api/v1/me/logout')).status);
  record('D1c', 'that token afterwards', 401, (await send('GET', '/api/v1/me')).status);
  S.logout = await signIn('agent');
  await send('GET', '/api/v1/me');
  record('D1', 'logout', 204, (await send('POST', '/api/v1/me/logout')).status);
  record('D1b', 'logged-out token GET /me', 401, (await send('GET', '/api/v1/me')).status);
  await signIn('agent');
  record('D2', 'new sign-in after logout', 200, (await send('GET', '/api/v1/me')).status);
  S.old = await signIn('agent');
  await send('GET', '/api/v1/me');
  S.neverUsed = await signIn('agent');
  await as('admin');
  record('D3', 'admin disables agent', 202, (await send('POST', '/api/v1/users/{userId}/disable', {params: {userId: AGENT_ID}})).status);
  await useSession(S.old);
  record('D4', 'old agent token: user service', [401, 403], (await send('GET', '/api/v1/me')).status);
  record('D4b', 'old agent token: client service', [401, 403], (await send('GET', '/api/v1/clients')).status);
  record('D4c', 'old agent token: account service', [401, 403], (await send('GET', '/api/v1/clients/{clientId}/accounts', {params: {clientId: RANDOM}})).status);
  await as('admin');
  record('D5', 'disable again', 409, (await send('POST', '/api/v1/users/{userId}/disable', {params: {userId: AGENT_ID}})).status);
  record('D6', 'admin disables self', [403, 409], (await send('POST', '/api/v1/users/{userId}/disable', {params: {userId: ADMIN_ID}})).status);
  await as('root');
  record('D6b', 'root disables root', [403, 409], (await send('POST', '/api/v1/users/{userId}/disable', {params: {userId: ROOT_ID}})).status);
  const list = await send('GET', '/api/v1/users', {query: {size: '100'}});
  record('D7', 'disabled agent still listed', 'DISABLED', list.json?.items?.find(u => u.id === AGENT_ID)?.status);
  await as('admin');
  record('D8', 'admin enables agent', 202, (await send('POST', '/api/v1/users/{userId}/enable', {params: {userId: AGENT_ID}})).status);
  await useSession(S.old);
  record('D9', 'old token still refused after enable', [401, 403], (await send('GET', '/api/v1/me')).status);
  await useSession(S.neverUsed);
  record('D9b', 'token signed in before disable but first used after enable', [401, 403], (await send('GET', '/api/v1/me')).status);
  await sleep(1100); // auth_time has whole-second precision; sign in after the cutoff second.
  S.agent = await signIn('agent');
  record('D10', 'new agent sign-in works', 200, (await send('GET', '/api/v1/me')).status);
  await as('admin');
  record('D11', 'enable active user', 409, (await send('POST', '/api/v1/users/{userId}/enable', {params: {userId: AGENT_ID}})).status);
}

// ---------- E. Credentials and recovery
if (want('E')) {
  const T = await signIn('agent');
  record('E8', 'agent password change', 204, (await send('POST', '/api/v1/me/password-changes', {body: {newPassword: 'LocalPass456!'}})).status);
  record('E8b', 'the changing session is ended', 401, (await send('GET', '/api/v1/me')).status);
  await sleep(1200);
  const T2 = await signIn('agent');
  await send('GET', '/api/v1/me');
  record('E9', 'settle with newer sign-in (nothing pending locally)', 409, (await send('POST', '/api/v1/me/credential-transition-completions')).status);
  await useSession(T);
  record('E10', 'settle with the old sign-in', 409, (await send('POST', '/api/v1/me/credential-transition-completions')).status);
  await useSession(T2);
  record('E11', 'short new password', [400, 409], (await send('POST', '/api/v1/me/password-changes', {body: {newPassword: 'short'}})).status);
  await as('admin');
  record('E6', 'admin-authorized reset', 202, (await send('POST', '/api/v1/users/{userId}/password-resets', {params: {userId: AGENT_ID}})).status);
  record('E6b', 'ADMIN_PASSWORD_RESET in inbox', true, !!(await waitMail(m => m.kind === 'ADMIN_PASSWORD_RESET')));
  record('E7', 'reset targeting root', 403, (await send('POST', '/api/v1/users/{userId}/password-resets', {params: {userId: ROOT_ID}})).status);
  S.agent = await signIn('agent');
  record('E7b', 'agent authorizes a reset', 403, (await send('POST', '/api/v1/users/{userId}/password-resets', {params: {userId: ADMIN_ID}})).status);
  const before = (await inbox()).user.filter(m => m.kind === 'PASSWORD_RESET_CODE').length;
  record('E1', 'public reset request', 202, (await send('POST', '/api/v1/password-reset-requests', {auth: 'none', body: {email: 'agent@scrooge.local'}})).status);
  let code = null;
  for (let i = 0; i < 20 && !code; i++) { const box = (await inbox()).user.filter(m => m.kind === 'PASSWORD_RESET_CODE' && m.recipient === 'agent@scrooge.local'); if (box.length > before) code = box[0].body; else await sleep(1000); }
  record('E1b', 'reset code in inbox', true, !!code);
  record('E2', 'unknown email reset request', 202, (await send('POST', '/api/v1/password-reset-requests', {auth: 'none', body: {email: `nobody.${n}@scrooge.local`}})).status);
  record('E5', 'wrong reset code', [400, 409], (await send('POST', '/api/v1/password-reset-completions', {auth: 'none', body: {email: 'agent@scrooge.local', code: 'wrong000', newPassword: 'LocalPass789!'}})).status);
  record('E5b', 'short reset password', [400, 409], (await send('POST', '/api/v1/password-reset-completions', {auth: 'none', body: {email: 'agent@scrooge.local', code, newPassword: 'short'}})).status);
  record('E3', 'complete reset with code', 204, (await send('POST', '/api/v1/password-reset-completions', {auth: 'none', body: {email: 'agent@scrooge.local', code, newPassword: 'LocalPass789!'}})).status);
  record('E4', 'reuse reset code', [400, 409], (await send('POST', '/api/v1/password-reset-completions', {auth: 'none', body: {email: 'agent@scrooge.local', code, newPassword: 'LocalPass790!'}})).status);
  S.agent = await signIn('agent');
  record('E3b', 'agent signs in again after the reset', 200, (await send('GET', '/api/v1/me')).status);
  await as('admin');
  record('E12', 'admin starts lost-TOTP recovery', 202, (await send('POST', '/api/v1/users/{userId}/mfa-recoveries', {params: {userId: AGENT_ID}, body: {verificationReference: 'ticket-123'}})).status);
  record('E14', 'recovery targeting root', [403, 409], (await send('POST', '/api/v1/users/{userId}/mfa-recoveries', {params: {userId: ROOT_ID}, body: {verificationReference: 'ticket-124'}})).status);
  S.agent = await signIn('agent');
  record('E14a', 'agent cannot start another user recovery while recovering', [401, 403], (await send('POST', '/api/v1/users/{userId}/mfa-recoveries', {params: {userId: ADMIN_ID}, body: {verificationReference: 'ticket-125'}})).status);
  await sleep(1200);
  S.agent = await signIn('agent');
  record('E13b', 'mark password + authenticator set up', true, /marked as set up/.test(await credentialSetup()));
  await send('GET', '/api/v1/me');
  record('E13', 'complete recovery with a newer sign-in', 204, (await send('POST', '/api/v1/me/mfa-recovery-completions')).status);
  record('E13d', 'completing again', [409], (await send('POST', '/api/v1/me/mfa-recovery-completions')).status);
  record('E13c', 'completion invalidates the agent token', 401, (await send('GET', '/api/v1/clients')).status);
  await sleep(1100);
  S.agent = await signIn('agent');
  record('E13e', 'agent works with a fresh sign-in', 200, (await send('GET', '/api/v1/clients')).status);
  record('E14b', 'agent cannot start another user recovery', 403, (await send('POST', '/api/v1/users/{userId}/mfa-recoveries', {params: {userId: ADMIN_ID}, body: {verificationReference: 'ticket-125'}})).status);
}

// ---------- F. Email change (changes the agent's email; runs after E)
if (want('F')) {
  const newEmail = `agent.${n}@scrooge.local`;
  await as('admin');
  const start = await send('POST', '/api/v1/users/{userId}/email-change-requests', {params: {userId: AGENT_ID}, body: {email: newEmail}});
  record('F1', 'admin starts email change', 202, start.status, `requestId=${start.json?.requestId}`);
  const mail = await waitMail(m => m.kind === 'EMAIL_CHANGE_CODE' && m.recipient === newEmail);
  record('F2', 'code sent to new address', true, !!mail);
  const code = mail?.body.split(' ')[0];
  S.agent = await signIn('agent');
  await send('GET', '/api/v1/me');
  await as('admin');
  record('F3a', 'admin redeems the code', [401, 403], (await send('POST', '/api/v1/users/{userId}/email-change-requests/{requestId}/verifications', {params: {userId: AGENT_ID, requestId: start.json?.requestId ?? ''}, body: {code}})).status);
  await useSession(S.agent);
  const redeem = await send('POST', '/api/v1/users/{userId}/email-change-requests/{requestId}/verifications', {params: {userId: AGENT_ID, requestId: start.json?.requestId ?? ''}, body: {code}});
  record('F3', 'redeem code', 202, redeem.status);
  await as('admin');
  let email = null;
  for (let i = 0; i < 15 && email !== newEmail; i++) { email = (await send('GET', '/api/v1/users/{userId}', {params: {userId: AGENT_ID}})).json?.email; if (email !== newEmail) await sleep(1000); }
  record('F3b', 'user shows new email', newEmail, email);
  record('F3c', 'EMAIL_CHANGED notice', true, !!(await waitMail(m => m.kind === 'EMAIL_CHANGED')));
  S.agent = await signIn('agent');
  await send('GET', '/api/v1/me');
  record('F4', 'reuse code', [401, 409], (await send('POST', '/api/v1/users/{userId}/email-change-requests/{requestId}/verifications', {params: {userId: AGENT_ID, requestId: start.json?.requestId ?? ''}, body: {code}})).status);
  await as('admin');
  const second = await send('POST', '/api/v1/users/{userId}/email-change-requests', {params: {userId: AGENT_ID}, body: {email: `agent.b.${n}@scrooge.local`}});
  await useSession(S.agent);
  record('F5', 'wrong code', 409, (await send('POST', '/api/v1/users/{userId}/email-change-requests/{requestId}/verifications', {params: {userId: AGENT_ID, requestId: second.json?.requestId ?? ''}, body: {code: '00000000'}})).status);
  await as('admin');
  record('F6', 'change to an email in use', 409, (await send('POST', '/api/v1/users/{userId}/email-change-requests', {params: {userId: AGENT_ID}, body: {email: 'admin@scrooge.local'}})).status);
  await useSession(S.agent);
  record('F7', 'agent starts email change', 403, (await send('POST', '/api/v1/users/{userId}/email-change-requests', {params: {userId: AGENT_ID}, body: {email: `self.${n}@scrooge.local`}})).status);
}

// ---------- G. Clients
let approved = null, second = null;
if (want('G') || want('H') || want('I') || want('L') || want('J') || want('M')) {
  await as('agent');
  const c1 = client('g1');
  const created = await send('POST', '/api/v1/clients', {body: c1});
  approved = created.json?.clientId;
  record('G1', 'create client', 201, created.status, `${created.json?.verificationStatus}/${created.json?.lifecycle}`);
  if (want('G')) {
    record('G2', 'first name 1 char', 400, (await send('POST', '/api/v1/clients', {body: client('g2a', {firstName: 'A'})})).status);
    record('G2b', 'bad email', 400, (await send('POST', '/api/v1/clients', {body: client('g2b', {email: 'nope'})})).status);
    record('G2c', 'postal code 3 chars', 400, (await send('POST', '/api/v1/clients', {body: client('g2c', {postalCode: '123'})})).status);
    record('G2d', 'address 4 chars', 400, (await send('POST', '/api/v1/clients', {body: client('g2d', {address: 'abcd'})})).status);
    record('G3', 'duplicate email', 409, (await send('POST', '/api/v1/clients', {body: client('g3', {email: c1.email})})).status);
    record('G3b', 'duplicate phone', 409, (await send('POST', '/api/v1/clients', {body: client('g3b', {phoneNumber: c1.phoneNumber})})).status);
  }
  const c2 = await send('POST', '/api/v1/clients', {body: client('g6')});
  second = c2.json?.clientId;
  if (want('G')) {
    const search = await send('GET', '/api/v1/clients', {query: {search: 'Uigb'}});
    record('G4', 'search by first name', true, !!search.json?.items?.some(i => i.clientId === approved));
    const unverified = await send('GET', '/api/v1/clients', {query: {lifecycle: 'INACTIVE', verificationStatus: 'UNVERIFIED'}});
    record('G5', 'filter INACTIVE+UNVERIFIED includes new client', true, !!unverified.json?.items?.some(i => i.clientId === approved));
    const active = await send('GET', '/api/v1/clients', {query: {lifecycle: 'ACTIVE', verificationStatus: 'APPROVED'}});
    record('G5b', 'filter ACTIVE+APPROVED excludes new client', false, !!active.json?.items?.some(i => i.clientId === approved));
    const paged = await send('GET', '/api/v1/clients', {query: {page: '0', size: '1'}});
    record('G6', 'page size 1 has next', true, paged.json?.items?.length === 1 && paged.json?.page?.hasNext === true);
  }
  const read = await send('GET', '/api/v1/clients/{clientId}', {params: {clientId: approved}});
  if (want('G')) {
    record('G7', 'read client', 200, read.status, `recordVersion=${read.json?.recordVersion}`);
    record('G8', 'read unknown client', 404, (await send('GET', '/api/v1/clients/{clientId}', {params: {clientId: RANDOM}})).status);
  }
  const v = read.json?.recordVersion ?? 0;
  const fields = ({clientId, legalEntityId, owningAgentId, lifecycle, verificationStatus, recordVersion, createdAt, updatedAt, ...rest}) => rest;
  const updated = await send('PUT', '/api/v1/clients/{clientId}', {params: {clientId: approved}, body: {...fields(read.json), recordVersion: v, expectedVersion: v, profileVersion: v, city: 'Singapore City'}});
  if (want('G')) {
    record('G9', 'update with current version', 200, updated.status, `recordVersion=${updated.json?.recordVersion}`);
    record('G10', 'update with stale version', 409, (await send('PUT', '/api/v1/clients/{clientId}', {params: {clientId: approved}, body: {...fields(read.json), recordVersion: v, expectedVersion: v, profileVersion: v, city: 'Stale'}})).status);
  }
  const verified = await send('POST', '/api/v1/clients/{clientId}/verify', {params: {clientId: approved}, body: null});
  if (want('G')) {
    record('G11', 'verify client', 200, verified.status, `${verified.json?.verificationStatus}/${verified.json?.lifecycle}`);
    record('G11b', 'client notification in inbox', true, (await inbox()).client.length > 0);
    record('G12', 'verify again (idempotent)', 200, (await send('POST', '/api/v1/clients/{clientId}/verify', {params: {clientId: approved}, body: null})).status);
    const cur = await send('GET', '/api/v1/clients/{clientId}', {params: {clientId: approved}});
    const w = cur.json?.recordVersion;
    const after = await send('PUT', '/api/v1/clients/{clientId}', {params: {clientId: approved}, body: {...fields(cur.json), recordVersion: w, expectedVersion: w, profileVersion: w, city: 'Singapore'}});
    record('G13', 'update after verification stays APPROVED', 'APPROVED', after.json?.verificationStatus, `status=${after.status}`);
    const activity = await send('GET', '/api/v1/clients/{clientId}/activity', {params: {clientId: approved}});
    record('G14', 'activity log', 200, activity.status, `entries=${activity.json?.items?.length} actions=${[...new Set((activity.json?.items ?? []).map(i => i.action))].join(',')}`);
    record('G15', 'delete client without accounts', 204, (await send('DELETE', '/api/v1/clients/{clientId}', {params: {clientId: second}})).status);
    record('G16', 'read deleted client', 404, (await send('GET', '/api/v1/clients/{clientId}', {params: {clientId: second}})).status);
    record('G17', 'deleted client not listed', false, !!(await send('GET', '/api/v1/clients', {query: {size: '100'}})).json?.items?.some(i => i.clientId === second));
    await as('admin');
    record('G18', 'admin reads client', 403, (await send('GET', '/api/v1/clients/{clientId}', {params: {clientId: approved}})).status);
    if (S.agent2 !== undefined) {
      await useSession(S.agent2);
      record('G19', "second agent reads first agent's client", [403, 404], (await send('GET', '/api/v1/clients/{clientId}', {params: {clientId: approved}})).status);
    }
  }
}

// ---------- H + I. Accounts and cross-service guards
let accountId = null;
if (want('H') || want('I')) {
  await as('agent');
  const body = {clientId: approved, accountType: 'Savings', accountStatus: 'Pending', openingDate: '2026-09-12', initialDeposit: 1250.5, currency: 'SGD', branchId: 'SG-CBD-01'};
  const key = `ui-account-${n}`;
  const opened = await send('POST', '/api/v1/accounts', {body, key});
  accountId = opened.json?.accountId;
  record('H1', 'open account', 201, opened.status);
  const replay = await send('POST', '/api/v1/accounts', {resend: true});
  record('H2', 'same key returns the same account', true, replay.json?.accountId === accountId, `status=${replay.status}`);
  const unverified = (await send('POST', '/api/v1/clients', {body: client('h3')})).json?.clientId;
  record('H3', 'open for unverified client (reported as unavailable)', 404, (await send('POST', '/api/v1/accounts', {body: {...body, clientId: unverified}})).status);
  record('H4', 'open for unknown client', 404, (await send('POST', '/api/v1/accounts', {body: {...body, clientId: RANDOM}})).status);
  record('H5', 'negative deposit', 400, (await send('POST', '/api/v1/accounts', {body: {...body, initialDeposit: -1}})).status);
  record('H5b', 'bad branchId', 400, (await send('POST', '/api/v1/accounts', {body: {...body, branchId: 'bad id!'}})).status);
  record('H5c', 'accountType over 40 chars', 400, (await send('POST', '/api/v1/accounts', {body: {...body, accountType: 'x'.repeat(41)}})).status);
  record('H6', 'read account', 200, (await send('GET', '/api/v1/accounts/{accountId}', {params: {accountId}})).status);
  record('H7', 'account listed for client', true, !!(await send('GET', '/api/v1/clients/{clientId}/accounts', {params: {clientId: approved}})).json?.items?.some?.(a => a.accountId === accountId));
  await as('admin');
  record('H8', 'admin reads account', [403, 404], (await send('GET', '/api/v1/accounts/{accountId}', {params: {accountId}})).status);
  await as('agent');
  record('I1', 'delete client that has an account', 409, (await send('DELETE', '/api/v1/clients/{clientId}', {params: {clientId: approved}})).status);
  record('H9', 'delete account', 204, (await send('DELETE', '/api/v1/accounts/{accountId}', {params: {accountId}})).status);
  record('H10', 'read deleted account', 404, (await send('GET', '/api/v1/accounts/{accountId}', {params: {accountId}})).status);
  // Recreate an account so later sections still have an approved client with an account-free lifecycle.
  let deleted = 0;
  const probe = (await send('POST', '/api/v1/clients', {body: client('i2')})).json?.clientId;
  await send('POST', '/api/v1/clients/{clientId}/verify', {params: {clientId: probe}, body: null});
  const acc = (await send('POST', '/api/v1/accounts', {body: {...body, clientId: probe}})).json?.accountId;
  await send('DELETE', '/api/v1/accounts/{accountId}', {params: {accountId: acc}});
  for (let i = 0; i < 20; i++) { deleted = (await send('DELETE', '/api/v1/clients/{clientId}', {params: {clientId: probe}})).status; if (deleted !== 409) break; await sleep(500 * (i + 1)); }
  record('I2', 'client delete allowed once its account is deleted', 204, deleted);
}

// ---------- K. Audit
if (want('K')) {
  await as('root');
  const list = await send('GET', '/api/v1/audit-events');
  const sources = [...new Set((list.json?.items ?? []).map(e => e.sourceService))];
  record('K1', 'root audit search', 200, list.status, `sources=${sources.join(',')}`);
  record('I4', 'audit includes Client and Account events', true, sources.includes('CLIENT_MANAGEMENT') && sources.includes('ACCOUNT_MANAGEMENT'), sources.join(','));
  const one = list.json?.items?.[0]?.eventId;
  const detail = await send('GET', '/api/v1/audit-events/{eventId}', {params: {eventId: one}});
  record('K2', 'read one audit event', 200, detail.status);
  record('K3', 'unknown audit event', 404, (await send('GET', '/api/v1/audit-events/{eventId}', {params: {eventId: RANDOM}})).status);
  await as('agent');
  record('K4', 'agent audit search', 403, (await send('GET', '/api/v1/audit-events')).status);
}

// ---------- L. Internal contracts
if (want('L')) {
  await as('agent');
  const refused = await send('POST', '/internal/v1/client-eligibility-checks', {secret: 'wrong-secret', body: {clientId: approved, requestingActorId: AGENT_ID, legalEntityId: 'SG-LOCAL'}});
  record('L1', 'machine token with wrong secret', 401, refused.status);
  const badScope = await send('POST', '/internal/v1/client-eligibility-checks', {scope: 'account-management/internal.access', body: {clientId: approved, requestingActorId: AGENT_ID, legalEntityId: 'SG-LOCAL'}});
  record('L1b', 'machine token with disallowed scope', 401, badScope.status);
  record('L2', 'machine token on a public route', [401, 403], (await send('GET', '/api/v1/clients', {auth: 'machine', machine: 'local-account-machine', scope: 'client-management/internal.access'})).status);
  const check = await send('POST', '/internal/v1/authorization-checks', {claims: true});
  record('L3', 'authorization check for agent session', 'AGENT', check.json?.role, `granted=${check.json?.granted}`);
  await as('root');
  record('L3b', 'authorization check for root session', 'ROOT_ADMIN', (await send('POST', '/internal/v1/authorization-checks', {claims: true})).json?.role);
  if (S.logout !== undefined) {
    await useSession(S.logout);
    const denied = await send('POST', '/internal/v1/authorization-checks', {claims: true});
    record('L4', 'authorization check for logged-out session', false, denied.json?.granted, `reason=${denied.json?.denialReason}`);
  }
  const eventId = crypto.randomUUID();
  const event = {schemaVersion: 1, eventId, idempotencyKey: `ui-${eventId}`, legalEntityId: 'SG-LOCAL', correlationId: `ui-${n}`, actorId: AGENT_ID, clientId: approved, action: 'CLIENT_READ', outcome: 'SUCCEEDED', occurredAt: new Date().toISOString()};
  const a1 = await send('POST', '/internal/v1/audit-events', {body: event});
  const a2 = await send('POST', '/internal/v1/audit-events', {resend: true});
  const a3 = await send('POST', '/internal/v1/audit-events', {body: {...event, action: 'CLIENT_UPDATED'}});
  record('L5', 'audit append, replay, conflicting replay', '201/200/409', `${a1.status}/${a2.status}/${a3.status}`, a1.status >= 400 ? a1.output.slice(0, 200) : '');
  const decision = body => send('POST', '/internal/v1/client-access-decisions', {body: {clientId: approved, requestingActorId: AGENT_ID, legalEntityId: 'SG-LOCAL', action: 'READ_ACCOUNTS', ...body}});
  const own = await decision({});
  record('L6', 'access decision for owner', true, own.json?.allowed, `status=${own.status}`);
  if (invitedId) { const other = await decision({requestingActorId: invitedId}); record('L6b', 'access decision for another agent', false, other.json?.allowed, `status=${other.status} reason=${other.json?.reason}`); }
  const entity = await decision({legalEntityId: 'SG-OTHER'});
  record('L6c', 'access decision for another legal entity', true, entity.status >= 400 || entity.json?.allowed === false, `status=${entity.status}`);
  const eligible = await send('POST', '/internal/v1/client-eligibility-checks', {body: {clientId: approved, requestingActorId: AGENT_ID, legalEntityId: 'SG-LOCAL'}});
  record('L7', 'eligibility for approved client', true, eligible.json?.eligible, `status=${eligible.status}`);
  await as('agent');
  const fresh = (await send('POST', '/api/v1/clients', {body: client('l7')})).json?.clientId;
  const notEligible = await send('POST', '/internal/v1/client-eligibility-checks', {body: {clientId: fresh, requestingActorId: AGENT_ID, legalEntityId: 'SG-LOCAL'}});
  record('L7b', 'eligibility for unverified client', false, notEligible.json?.eligible, `reason=${notEligible.json?.reason}`);
  const reserve = () => send('POST', '/internal/v1/client-lifecycle-reservations', {body: {clientId: approved, requestingActorId: AGENT_ID, legalEntityId: 'SG-LOCAL', leaseDurationSeconds: 30}});
  const r1 = await reserve();
  record('L8', 'acquire reservation', 201, r1.status);
  const r1again = await send('POST', '/internal/v1/client-lifecycle-reservations', {resend: true});
  record('L8b', 'same key returns the same reservation', true, r1again.json?.reservationId === r1.json?.reservationId, `status=${r1again.status}`);
  const other = await reserve();
  record('L8c', 'a new key gets a second reservation (several accounts may open at once)', true, other.status === 201 && other.json?.reservationId !== r1.json?.reservationId);
  await send('POST', '/internal/v1/client-lifecycle-reservations/{reservationId}/release', {params: {reservationId: other.json?.reservationId}, body: {reason: 'ACCOUNT_CREATION_FAILED'}});
  await as('agent');
  record('I3', 'client delete while reserved', 409, (await send('DELETE', '/api/v1/clients/{clientId}', {params: {clientId: approved}})).status);
  record('L9', 'release reservation', 200, (await send('POST', '/internal/v1/client-lifecycle-reservations/{reservationId}/release', {params: {reservationId: r1.json?.reservationId}, body: {reason: 'ACCOUNT_CREATION_FAILED'}})).status);
  const r2 = await reserve();
  record('L9b', 'commit reservation', [200, 409], (await send('POST', '/internal/v1/client-lifecycle-reservations/{reservationId}/commit', {params: {reservationId: r2.json?.reservationId}, body: null})).status);
  record('L9c', 'commit unknown reservation', 404, (await send('POST', '/internal/v1/client-lifecycle-reservations/{reservationId}/commit', {params: {reservationId: RANDOM}, body: null})).status);
  const summary = await send('GET', '/internal/v1/client-account-summaries/{clientId}', {params: {clientId: approved}});
  record('L10', 'account summary with legal-entity header', 200, summary.status, `count=${summary.json?.activeAccountCount}`);
  record('L10b', 'account summary without header', [400, 403], (await send('GET', '/internal/v1/client-account-summaries/{clientId}', {params: {clientId: approved}, headers: {'X-Legal-Entity-ID': ''}})).status);
  record('L10c', 'account summary for another legal entity', [400, 403, 404], (await send('GET', '/internal/v1/client-account-summaries/{clientId}', {params: {clientId: approved}, headers: {'X-Legal-Entity-ID': 'SG-OTHER'}})).status);
  record('L12', 'Client route with a User-Management-scoped token', [401, 403], (await send('POST', '/internal/v1/client-access-decisions', {machine: 'local-client-machine', scope: 'user-management/authorization.check', body: {clientId: approved, requestingActorId: AGENT_ID, legalEntityId: 'SG-LOCAL', action: 'READ_ACCOUNTS'}})).status);
}

// ---------- M. Resilience (Overview buttons)
if (want('M')) {
  await as('agent');
  await service('user', 'stop');
  record('M1', 'User stopped: Client fails closed', 503, (await send('GET', '/api/v1/clients')).status);
  record('M1b', 'User stopped: Account fails closed', 503, (await send('GET', '/api/v1/clients/{clientId}/accounts', {params: {clientId: approved}})).status);
  await service('user', 'start');
  record('M4', 'data survives a User restart', 200, (await send('GET', '/api/v1/clients/{clientId}', {params: {clientId: approved}})).status);
  const doomed = (await send('POST', '/api/v1/clients', {body: client('m2')})).json?.clientId;
  await service('account', 'stop');
  record('M2', 'Account stopped: client delete fails closed', 503, (await send('DELETE', '/api/v1/clients/{clientId}', {params: {clientId: doomed}})).status);
  await service('account', 'start');
  await service('client', 'stop');
  record('M3', 'Client stopped: account opening fails closed', 503, (await send('POST', '/api/v1/accounts', {body: {clientId: approved, accountType: 'Savings', accountStatus: 'Pending', openingDate: '2026-09-12', initialDeposit: 10, currency: 'SGD', branchId: 'SG-CBD-01'}})).status);
  await service('client', 'start');
  record('M4b', 'client data survives a Client restart', 200, (await send('GET', '/api/v1/clients/{clientId}', {params: {clientId: approved}})).status);
}

// ---------- J. Promotion (irreversible at the end)
if (want('J')) {
  await as('root');
  const started = await send('POST', '/api/v1/users/{userId}/promotion-transitions', {params: {userId: AGENT_ID}});
  const tid = started.json?.transitionId;
  record('J1', 'start promotion while agent owns clients', 'BLOCKED', started.json?.status, `status=${started.status}`);
  const block = await send('GET', '/internal/v1/agent-assignment-transitions/{transitionId}', {params: {transitionId: tid}});
  record('J2', 'assignment block active with clients remaining', true, block.json?.blockActive === true && block.json?.remainingAssignmentCount >= 1, JSON.stringify(block.json));
  await as('agent');
  record('J3', 'agent creates client during block', [403, 409], (await send('POST', '/api/v1/clients', {body: client('j3')})).status);
  await as('root');
  record('J4', 'complete while clients remain', 409, (await send('POST', '/api/v1/users/{userId}/promotion-transitions/{transitionId}/complete', {params: {userId: AGENT_ID, transitionId: tid}})).status);
  record('J5', 'cancel promotion', 200, (await send('DELETE', '/api/v1/users/{userId}/promotion-transitions/{transitionId}', {params: {userId: AGENT_ID, transitionId: tid}})).status);
  await as('agent');
  record('J5b', 'agent can create clients after cancel', 201, (await send('POST', '/api/v1/clients', {body: client('j5')})).status);
  await as('admin');
  record('J6', 'admin starts promotion', [403, 409], (await send('POST', '/api/v1/users/{userId}/promotion-transitions', {params: {userId: AGENT_ID}})).status);
  await as('root');
  record('J7', 'promote an Admin', [403, 409], (await send('POST', '/api/v1/users/{userId}/promotion-transitions', {params: {userId: ADMIN_ID}})).status);
  const again = await send('POST', '/api/v1/users/{userId}/promotion-transitions', {params: {userId: AGENT_ID}});
  const tid2 = again.json?.transitionId;
  await as('agent');
  const mine = (await send('GET', '/api/v1/clients', {query: {size: '100'}})).json?.items ?? [];
  for (const c of mine) {
    const accounts = (await send('GET', '/api/v1/clients/{clientId}/accounts', {params: {clientId: c.clientId}})).json?.items ?? [];
    for (const a of accounts) await send('DELETE', '/api/v1/accounts/{accountId}', {params: {accountId: a.accountId}});
    for (let i = 0; i < 20; i++) { const s = (await send('DELETE', '/api/v1/clients/{clientId}', {params: {clientId: c.clientId}})).status; if (s !== 409 && s !== 503) break; await sleep(500 * (i + 1)); }
  }
  const zero = await send('GET', '/internal/v1/agent-assignment-transitions/{transitionId}', {params: {transitionId: tid2}});
  record('J8', 'no assignments remain', 0, zero.json?.remainingAssignmentCount);
  await as('root');
  record('J9', 'complete promotion', 200, (await send('POST', '/api/v1/users/{userId}/promotion-transitions/{transitionId}/complete', {params: {userId: AGENT_ID, transitionId: tid2}})).status);
  record('J9b', 'promoted user is ADMIN', 'ADMIN', (await send('GET', '/api/v1/users/{userId}', {params: {userId: AGENT_ID}})).json?.role);
  await signIn('agent');
  record('J9c', 'ex-agent refused by Client Management', 403, (await send('GET', '/api/v1/clients')).status);
}

await page.screenshot({path: new URL('scenarios-final.png', output).pathname, fullPage: false});
fs.writeFileSync(new URL('scenarios-results.json', output), JSON.stringify(results, null, 2));
console.log(`\n${results.filter(r => r.ok).length}/${results.length} passed; page errors: ${JSON.stringify(pageErrors)}`);
await browser.close();

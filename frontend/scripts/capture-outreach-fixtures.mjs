/** Run with --scenarios against the disposable local demo database. Resets the seed before and after. */
import { mkdir, writeFile } from 'node:fs/promises';
const base = process.env.OUTREACH_MANAGEMENT_URL ?? 'http://127.0.0.1:8086';
if (!['localhost', '127.0.0.1'].includes(new URL(base).hostname)) throw new Error('Fixture capture is local demo only');
if (!process.argv.includes('--scenarios'))
  throw new Error('Use --scenarios to capture the complete fixture set. This resets the local synthetic demo data.');
const dir = new URL('../src/mock/outreach/fixtures/', import.meta.url);
await mkdir(dir, { recursive: true });
async function token(persona) {
  const r = await fetch('http://127.0.0.1:9099/dev/tokens', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ persona, scopes: ['engagement-outreach/outreach.read', 'engagement-outreach/outreach.write'] }),
  });
  if (!r.ok) throw new Error(`Token service: ${r.status}`);
  return (await r.json()).accessToken;
}
const maya = await token('maya'),
  nadia = await token('nadia');
async function call(path, who = maya, body, method = 'GET') {
  const r = await fetch(`${base}/api/v1/outreach${path}`, {
    method,
    headers: { Authorization: `Bearer ${who}`, 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID() },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const data = r.status === 204 ? null : await r.json();
  if (!r.ok) throw new Error(`${path}: ${r.status} ${JSON.stringify(data)}`);
  return data;
}
if (process.argv.includes('--reset') || process.argv.includes('--scenarios')) await call('/admin/demo/reset', nadia, {}, 'POST');
const capture = { capturedAt: new Date().toISOString(), reads: {}, scenarios: [], problems: {} };
async function readAll() {
  const reads = {};
  const get = async (path, who = maya) => {
    reads[`${who === maya ? 'agent' : 'admin'}:${path}`] = await call(path, who);
    return reads[`${who === maya ? 'agent' : 'admin'}:${path}`];
  };
  await get('/queue?limit=100');
  await get('/me/summary');
  const campaigns = await get('/campaigns?includeEnded=true');
  for (const c of campaigns) {
    await get(`/campaigns/${c.campaignId}`);
    for (const status of ['ELIGIBLE', 'CALLBACK_HELD', 'LIMITED', 'CAPPED', 'CONVERTED', 'DECLINED', 'SUPPRESSED', 'INELIGIBLE', 'CONTROL'])
      await get(`/campaigns/${c.campaignId}/queue?size=100&status=${status}`);
    await get(`/campaigns/${c.campaignId}/stats`);
    await get(`/campaigns/${c.campaignId}/stats`, nadia);
  }
  const admins = await get('/admin/campaigns', nadia);
  for (const c of admins) await get(`/admin/campaigns/${c.campaignId}`, nadia);
  reads['admin:/campaigns/preview'] = await call(
    '/campaigns/preview',
    nadia,
    { kind: 'SALES', product: 'FIXED_DEPOSIT', criteria: { all: [{ field: 'ageYears', op: 'gte', value: 18 }] }, productFit: [] },
    'POST',
  );
  const queue = reads['agent:/queue?limit=100'];
  const ids = new Set([
    ...queue.items.map((x) => x.client.clientId),
    ...[1, 2, 3, 4, 5].map((n) => `5e1e0000-0000-4000-8000-${String(n).padStart(12, '0')}`),
  ]);
  for (const [key, value] of Object.entries(reads))
    if (key.startsWith('agent:/campaigns/') && key.includes('/queue?')) for (const x of value.items) ids.add(x.client.clientId);
  for (const id of ids) {
    await get(`/clients/${id}`);
    await get(`/clients/${id}/attempts?size=100`);
    await get(`/clients/${id}/timeline?size=100`);
  }
  return reads;
}
capture.reads = await readAll();
try {
  const scenarios = [
    ['tan-interested', 1, 'CAMPAIGN', 1, 'INTERESTED'],
    ['tan-converted', 1, 'CAMPAIGN', 1, 'CONVERTED'],
    ['rajesh-unreachable', 2, 'RELATIONSHIP', 3, 'NO_ANSWER'],
    ['ahmad-closed', 3, 'RELATIONSHIP', null, 'DO_NOT_CONTACT'],
  ];
  for (const [name, n, purpose, c, outcome] of scenarios) {
    const clientId = `5e1e0000-0000-4000-8000-${String(n).padStart(12, '0')}`;
    const body = {
      direction: 'OUTBOUND',
      channel: 'PHONE',
      purpose,
      campaignId: c ? `ca000000-0000-4000-8000-${String(c).padStart(12, '0')}` : null,
      outcome,
    };
    const response = await call(`/clients/${clientId}/attempts`, maya, body, 'POST');
    const after = await readAll();
    capture.scenarios.push({
      name,
      clientId,
      body,
      response,
      reads: Object.fromEntries(
        Object.entries(after).filter(
          ([k]) =>
            k.startsWith(`agent:/clients/${clientId}`) ||
            k.includes('/queue') ||
            k.includes('/stats') ||
            k.includes('/me/summary') ||
            k.includes('/campaigns?'),
        ),
      ),
    });
  }
  // Capture the service's exact hard-block and soft-rule responses.
  const errorCall = async (id, body) => {
    const r = await fetch(`${base}/api/v1/outreach/clients/${id}/attempts`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${maya}`, 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID() },
      body: JSON.stringify(body),
    });
    return { status: r.status, body: await r.json() };
  };
  const input = { direction: 'OUTBOUND', channel: 'PHONE', purpose: 'RELATIONSHIP', outcome: 'CONNECTED' };
  capture.problems.hard = await errorCall('5e1e0000-0000-4000-8000-000000000003', input);
  await call('/admin/demo/reset', nadia, {}, 'POST');
  await call('/clients/5e1e0000-0000-4000-8000-000000000004/attempts', maya, input, 'POST');
  capture.problems.soft = await errorCall('5e1e0000-0000-4000-8000-000000000004', input);
  if (capture.problems.hard.status !== 422 || capture.problems.soft.status !== 409)
    throw new Error('The demo did not produce the expected hard/soft contact errors');
} finally {
  await call('/admin/demo/reset', nadia, {}, 'POST');
}
await writeFile(new URL('captured.json', dir), JSON.stringify(capture, null, 2) + '\n');
console.log(`Captured ${Object.keys(capture.reads).length} real API responses`);

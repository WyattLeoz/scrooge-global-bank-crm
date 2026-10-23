import type { TransportRequest, TransportResponse } from '@/api/http';
import type * as T from '@/api/outreachTypes';
import { label } from '@/lib/outreachLabels';
import captured from './outreach/fixtures/captured.json';
interface Capture {
  capturedAt: string;
  problems: Record<string, { status: number; body: Record<string, unknown> }>;
  reads: Record<string, unknown>;
  scenarios: {
    name: string;
    clientId: string;
    body: T.LogAttemptRequest;
    response: T.LogAttemptResponse;
    reads: Record<string, unknown>;
  }[];
}
const fixture = captured as unknown as Capture;
// Shift captured timestamps together, never recompute engagement, eligibility or scores.
const dayShift = Math.floor((Date.now() + 8 * 3600000) / 86400000) - Math.floor((Date.parse(fixture.capturedAt) + 8 * 3600000) / 86400000);
function fresh<T>(value: T): T {
  return JSON.parse(JSON.stringify(value), (_key, v: unknown) =>
    typeof v === 'string' && /^\d{4}-\d\d-\d\dT\d\d:\d\d/.test(v) && Number.isFinite(Date.parse(v))
      ? new Date(Date.parse(v) + dayShift * 86400000).toISOString()
      : v,
  ) as T;
}
const storageKey = 'outreach-captured-demo-v1';
function loadReads(): Record<string, unknown> {
  try {
    const saved = sessionStorage.getItem(storageKey);
    if (saved) return JSON.parse(saved) as Record<string, unknown>;
  } catch {
    /* Tests and private browsers can use memory. */
  }
  return fresh(fixture.reads);
}
let reads = loadReads();
const replays = new Map<string, { body: string; path: string; response: unknown }>();
const completed = new Set<string>();
const closures = new Map<string, T.Closure>();
const get = <T>(key: string) => structuredClone(reads[key]) as T;
function page<T>(items: T[], q: URLSearchParams): T.Page<T> {
  const page = Math.max(0, Number(q.get('page') ?? 0)),
    size = Math.min(100, Math.max(1, Number(q.get('size') ?? 20))),
    totalPages = Math.ceil(items.length / size);
  return {
    items: items.slice(page * size, (page + 1) * size),
    page: { page, size, totalElements: items.length, totalPages, hasNext: page + 1 < totalPages, hasPrevious: page > 0 },
  };
}
export function outreachMock(req: TransportRequest, user: { id: string; role: string }): TransportResponse {
  const url = new URL(req.path, 'http://mock'),
    path = url.pathname.replace('/api/v1/outreach', ''),
    q = url.searchParams,
    admin = user.role === 'ADMIN' || user.role === 'ROOT_ADMIN';
  const reply = (body: unknown, status = 200): TransportResponse => {
    try {
      sessionStorage.setItem(storageKey, JSON.stringify(reads));
    } catch {
      /* Memory fallback. */
    }
    return {
      status,
      headers: { 'x-correlation-id': req.headers['X-Correlation-ID'] },
      body,
    };
  };
  const problem = (status: number, code: string, detail: string, extra: Record<string, unknown> = {}) =>
    reply(
      {
        type: `https://api.scrooge.example/problems/${code}`,
        title: detail,
        detail,
        status,
        code,
        correlationId: req.headers['X-Correlation-ID'],
        ...extra,
      },
      status,
    );
  const isStats = /^\/campaigns\/[^/]+\/stats$/.test(path);
  const adminOnly = path.startsWith('/admin/') || (req.method !== 'GET' && (/^\/campaigns/.test(path) || path.includes('/closures')));
  if (path === '/me') return reply({ userId: user.id, role: user.role });
  if ((adminOnly && !admin) || (!adminOnly && !isStats && admin))
    return problem(403, 'operation-forbidden', 'This area is not available to your role');
  const role = admin ? 'admin' : 'agent';
  if (req.method === 'GET') {
    if (path === '/queue') {
      const rows = get<T.QueueResponse>('agent:/queue?limit=100').items;
      return reply({ items: rows.filter((r) => !q.get('kind') || r.kind === q.get('kind')).slice(0, Number(q.get('limit') ?? 50)) });
    }
    if (path === '/campaigns')
      return reply(
        get<T.Campaign[]>('agent:/campaigns?includeEnded=true').filter((c) => q.get('includeEnded') === 'true' || c.status !== 'ENDED'),
      );
    const campaignQueue = path.match(/^\/campaigns\/([^/]+)\/queue$/);
    if (campaignQueue) {
      const stored = get<T.Page<T.QueueItem>>(`agent:${path}?size=100&status=${q.get('status') ?? 'ELIGIBLE'}`);
      return stored
        ? reply(
            page(
              stored.items.filter((r) => !q.get('tier') || r.priority?.tier === q.get('tier')),
              q,
            ),
          )
        : problem(404, 'campaign-not-found', 'Not found');
    }
    if (path.endsWith('/attempts')) {
      const stored = get<T.Page<T.Attempt>>(`agent:${path}?size=100`);
      if (!stored) return problem(404, 'client-not-found', 'Client not found');
      return reply(
        page(
          stored.items.filter(
            (a) =>
              (!q.get('campaignId') || a.campaign?.campaignId === q.get('campaignId')) &&
              (!q.get('outcome') || a.outcome === q.get('outcome')) &&
              (!q.get('channel') || a.channel === q.get('channel')) &&
              (!q.get('from') || Date.parse(a.occurredAt) >= Date.parse(q.get('from')!)) &&
              (!q.get('to') || Date.parse(a.occurredAt) <= Date.parse(q.get('to')!)),
          ),
          q,
        ),
      );
    }
    if (path.endsWith('/timeline')) {
      const stored = get<T.Page<T.TimelineEntry>>(`agent:${path}?size=100`);
      if (!stored) return problem(404, 'client-not-found', 'Client not found');
      return reply(
        page(
          stored.items.filter((e) => !q.get('types') || q.get('types')!.split(',').includes(e.type)),
          q,
        ),
      );
    }
    const value = reads[`${role}:${path}`];
    return value !== undefined
      ? reply(structuredClone(value))
      : problem(404, path.startsWith('/clients') ? 'client-not-found' : 'not-found', 'Not found');
  }
  const body = req.body as Record<string, unknown>,
    idem = req.headers['Idempotency-Key'],
    replayKey = `${user.id}:${idem}`;
  if (idem && replays.has(replayKey)) {
    const r = replays.get(replayKey)!;
    return r.path !== path || r.body !== JSON.stringify(body)
      ? problem(409, 'idempotency-key-reused', 'This request key was used for a different input')
      : reply(r.response);
  }
  const recorded = (value: unknown) => {
    if (idem) replays.set(replayKey, { path, body: JSON.stringify(body), response: value });
    return reply(value, 201);
  };
  if (path === '/admin/demo/reset') {
    reads = fresh(fixture.reads);
    replays.clear();
    completed.clear();
    closures.clear();
    return reply({ clients: 60 });
  }
  if (path === '/admin/jobs/nightly-evaluation/run') return reply({ status: 'RAN', processed: 60, took: 'PT0.1S' });
  const attempt = path.match(/^\/clients\/([^/]+)\/attempts$/);
  if (attempt) {
    const id = attempt[1],
      profile = get<T.ClientProfile>(`agent:/clients/${id}`);
    if (!profile) return problem(404, 'client-not-found', 'Client not found');
    if (profile.engagement.state === 'CLOSED')
      return reply({ ...fresh(fixture.problems.hard.body), correlationId: req.headers['X-Correlation-ID'] }, 422);
    if (id.endsWith('000004') && !(body.acknowledgedViolations as string[] | undefined)?.includes('DAILY_LIMIT'))
      return reply({ ...fresh(fixture.problems.soft.body), correlationId: req.headers['X-Correlation-ID'] }, 409);
    const scenario = fixture.scenarios.find(
      (s) =>
        s.clientId === id &&
        s.body.outcome === body.outcome &&
        s.body.purpose === body.purpose &&
        s.body.campaignId === (body.campaignId ?? null) &&
        !completed.has(s.name),
    );
    if (scenario) {
      const after = fresh(scenario.reads);
      for (const [k, v] of Object.entries(after)) {
        if (k.startsWith(`agent:/clients/${id}`)) reads[k] = v;
        else if (k.includes('/queue')) {
          const next = v as T.QueueResponse;
          const current = reads[k] as T.QueueResponse | undefined;
          if (current)
            reads[k] = {
              ...current,
              items: [...current.items.filter((r) => r.client.clientId !== id), ...next.items.filter((r) => r.client.clientId === id)],
            };
        } else if (k.includes('/stats') || k.endsWith('/me/summary') || k.includes('/campaigns?')) reads[k] = v;
      }
      completed.add(scenario.name);
      return recorded(fresh(scenario.response));
    }
    const now = new Date().toISOString(),
      input = body as unknown as T.LogAttemptRequest;
    const row: T.Attempt = {
      attemptId: crypto.randomUUID(),
      recordedAt: now,
      occurredAt: input.occurredAt ?? now,
      agentId: user.id,
      direction: input.direction,
      channel: input.channel,
      purpose: input.purpose,
      outcome: input.outcome,
      campaign: input.campaignId
        ? { campaignId: input.campaignId, name: profile.campaigns.find((c) => c.campaignId === input.campaignId)?.name ?? '' }
        : null,
      durationSec: input.durationSec,
      notes: input.notes,
      ruleOverrides: input.acknowledgedViolations ?? [],
      backdated: false,
    };
    const key = `agent:/clients/${id}/attempts?size=100`,
      history = get<T.Page<T.Attempt>>(key);
    history.items.unshift(row);
    reads[key] = history;
    const timelineKey = `agent:/clients/${id}/timeline?size=100`,
      timeline = get<T.Page<T.TimelineEntry>>(timelineKey);
    timeline.items.unshift({
      type: 'ATTEMPT',
      at: row.occurredAt,
      refId: row.attemptId,
      title: `${label(row.outcome)} recorded`,
      detail: row.notes,
    });
    reads[timelineKey] = timeline;
    return recorded({
      attempt: row,
      summary: `${label(input.outcome)} recorded for ${profile.client.displayName}`,
      effects: { membershipChanges: [], warnings: [] },
    });
  }
  if (req.method === 'DELETE' && path.startsWith('/callbacks/')) {
    const id = path.split('/').at(-1);
    for (const [k, v] of Object.entries(reads)) {
      if (/^agent:\/clients\/[^/]+$/.test(k)) {
        const p = v as T.ClientProfile;
        if (p.openCallback?.callbackId === id) p.openCallback = null;
      }
      if (k.includes('/queue')) {
        const p = v as T.QueueResponse;
        p.items = p.items.filter((r) => r.itemId !== `cb-${id}`);
      }
    }
    return reply(null, 204);
  }
  if (path === '/campaigns/preview') {
    const b = body as unknown as T.CampaignPreviewRequest;
    if (!b.criteria?.all?.length)
      return problem(400, 'invalid-criteria', "'all' must be a non-empty list of conditions", { pointer: '/all' });
    // Captured preview only: mock editing does not evaluate targeting logic.
    const stored = reads['admin:/campaigns/preview'];
    return stored
      ? reply(stored)
      : reply({ evaluated: 60, matching: 0, byState: {}, byAgent: {}, byTier: {}, topExcludingCondition: null });
  }
  const campaigns = get<T.CampaignAdmin[]>('admin:/admin/campaigns');
  if (path === '/campaigns' && req.method === 'POST') {
    const definition = body as unknown as T.CampaignDefinition;
    const now = new Date().toISOString();
    const c: T.CampaignAdmin = {
      ...definition,
      campaignId: crypto.randomUUID(),
      status: 'DRAFT',
      productFit: definition.productFit ?? [],
      controlShare: 0,
      createdBy: user.id,
      createdAt: now,
      updatedAt: now,
      recordVersion: 0,
      membershipCounts: {},
    };
    campaigns.push(c);
    reads['admin:/admin/campaigns'] = campaigns;
    reads[`admin:/admin/campaigns/${c.campaignId}`] = c;
    return recorded(c);
  }
  const campaign = path.match(/^\/campaigns\/([^/]+)(?:\/(activate|pause|end))?$/);
  if (campaign) {
    const c = campaigns.find((c) => c.campaignId === campaign[1]);
    if (!c) return problem(404, 'campaign-not-found', 'Not found');
    if (req.method === 'PUT') {
      if (body.recordVersion !== c.recordVersion) return problem(409, 'stale-version', 'The campaign changed since it was loaded');
      Object.assign(c, body, { controlShare: 0, recordVersion: c.recordVersion + 1 });
    } else {
      const target = { activate: 'ACTIVE', pause: 'PAUSED', end: 'ENDED' }[campaign[2]] as T.CampaignStatus;
      if (!target || c.status === 'ENDED' || (c.status === 'DRAFT' && target !== 'ACTIVE'))
        return problem(409, 'illegal-transition', 'This campaign transition is unavailable');
      c.status = target;
      c.recordVersion++;
    }
    c.updatedAt = new Date().toISOString();
    reads['admin:/admin/campaigns'] = campaigns;
    reads[`admin:/admin/campaigns/${c.campaignId}`] = c;
    return reply(c);
  }
  const closure = path.match(/^\/clients\/([^/]+)\/closures(?:\/([^/]+)\/reopen)?$/);
  if (closure) {
    const id = closure[1];
    if (closure[2]) {
      const value = closures.get(closure[2]);
      if (!value || value.clientId !== id) return problem(404, 'closure-not-found', 'Closure not found');
      value.reopenedAt = new Date().toISOString();
      value.reopenedBy = user.id;
      return reply(value);
    }
    if ([...closures.values()].some((c) => c.clientId === id && !c.reopenedAt))
      return problem(409, 'already-closed', 'Client is already closed');
    const value: T.Closure = {
      clientId: id,
      closureId: crypto.randomUUID(),
      reason: body.reason as T.ClosureReason,
      closedBy: user.id,
      closedAt: new Date().toISOString(),
    };
    closures.set(value.closureId, value);
    return recorded(value);
  }
  return problem(404, 'not-found', 'Not found');
}

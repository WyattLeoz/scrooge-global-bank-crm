import type { TransportRequest, TransportResponse } from '@/api/http';
import type * as T from '@/api/outreachTypes';
import type { Client, CrmUser } from '@/api/types';
import { endOfSgDay, sgDate } from '@/lib/clientCalendar';
import { label } from '@/lib/outreachLabels';
import { MOCK_USER_IDS } from './seed';

// In-browser stand-in for Engagement & Outreach: contact history, callbacks and contact rules. Like the service, it
// keeps no client facts and asks (mock) Client Management which clients the caller may see. It checks the closure and
// the cooldown, rolling and daily limits; the service owns the rest of the rules.

interface StoredAttempt extends T.Attempt {
  clientId: string;
}
interface StoredCallback {
  callbackId: string;
  clientId: string;
  /** The Agent who booked it: the queue lists the caller's own callbacks. */
  agentId: string;
  dueAt: string;
  requestedAt: string;
  status: 'OPEN' | 'COMPLETED' | 'CANCELLED';
}
interface State {
  attempts: StoredAttempt[];
  callbacks: StoredCallback[];
  closures: { closureId: string; clientId: string; reason: T.ClosureReason; closedAt: string }[];
  cooldowns: Record<string, string>;
}

const STORAGE_KEY = 'outreach-demo-v2';
const DAY = 86_400_000;
const ROLLING_LIMIT = 4;
const ROLLING_WINDOW_DAYS = 30;
const COOLDOWN_DAYS = 30;
const MAX_CALLBACK_DAYS = 30;
const REQUEST_FIELDS = new Set([
  'direction',
  'channel',
  'purpose',
  'outcome',
  'callbackAt',
  'occurredAt',
  'durationSec',
  'notes',
  'acknowledgedViolations',
]);

const dayFormat = new Intl.DateTimeFormat('en-GB', { timeZone: 'Asia/Singapore', day: 'numeric', month: 'short' });
const timeFormat = new Intl.DateTimeFormat('en-GB', { timeZone: 'Asia/Singapore', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
const dayTime = (instant: string) => `${dayFormat.format(new Date(instant))} ${timeFormat.format(new Date(instant))}`;

let state: State | null = load();
const replays = new Map<string, { path: string; body: string; response: T.LogAttemptResponse }>();

function load(): State | null {
  try {
    const saved = sessionStorage.getItem(STORAGE_KEY);
    return saved ? (JSON.parse(saved) as State) : null;
  } catch {
    return null;
  }
}

function save() {
  try {
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify(state));
  } catch {
    /* Tests and private browsers keep it in memory. */
  }
}

/** A few weeks of history around today, for clients of the mock seed. */
function seed(clients: Client[]): State {
  const today = sgDate(new Date());
  const at = (days: number, time: string) => new Date(Date.parse(`${today}T${time}:00+08:00`) + days * DAY).toISOString();
  const find = (first: string, last: string) => clients.find((c) => c.firstName === first && c.lastName === last);
  const next: State = { attempts: [], callbacks: [], closures: [], cooldowns: {} };
  const attempt = (client: Client | undefined, occurredAt: string, outcome: T.Outcome, extra: Partial<T.Attempt> = {}) => {
    if (!client) return undefined;
    const row: StoredAttempt = {
      attemptId: crypto.randomUUID(),
      clientId: client.clientId,
      occurredAt,
      recordedAt: occurredAt,
      agentId: client.owningAgentId,
      direction: 'OUTBOUND',
      channel: 'PHONE',
      purpose: 'RELATIONSHIP',
      outcome,
      ruleOverrides: [],
      backdated: false,
      ...extra,
    };
    next.attempts.push(row);
    return row;
  };
  const callback = (source: StoredAttempt | undefined, dueAt: string) => {
    if (!source) return;
    source.callbackAt = dueAt;
    next.callbacks.push({
      callbackId: crypto.randomUUID(),
      clientId: source.clientId,
      agentId: source.agentId,
      dueAt,
      requestedAt: source.occurredAt,
      status: 'OPEN',
    });
  };

  // Overdue, and tried often enough this month that another call breaks the rolling limit.
  const siti = find('Siti', 'Aminah');
  attempt(siti, at(-25, '10:15'), 'NO_ANSWER');
  attempt(siti, at(-18, '14:30'), 'NO_ANSWER');
  attempt(siti, at(-11, '11:00'), 'NO_ANSWER');
  callback(attempt(siti, at(-6, '17:20'), 'CALLBACK_REQUESTED', { notes: 'Asked to call back after her shift ends.' }), at(-2, '18:00'));
  // Due later today.
  const soon = Math.floor((Date.now() + 2 * 3_600_000) / 900_000) * 900_000;
  const dueToday = new Date(Math.min(soon, Date.parse(endOfSgDay(today)) - 60_000)).toISOString();
  const grace = find('Grace', 'Lim');
  callback(
    attempt(grace, at(-3, '15:00'), 'CALLBACK_REQUESTED', { notes: 'Wants to go through fixed deposit rates when she is free.' }),
    dueToday,
  );
  const amelia = find('Amelia', 'Tan');
  attempt(amelia, at(-40, '09:30'), 'CONNECTED', { channel: 'EMAIL', notes: 'Sent the travel card fee waiver details.' });
  attempt(amelia, at(-14, '19:10'), 'CONNECTED', { notes: 'Talked through the home loan repricing. Will send a comparison.' });
  // Booked by Maya before the client moved to Wei Jie: still in Maya's queue, but no longer one of her clients.
  callback(attempt(find('Benjamin', 'Chua'), at(-10, '12:00'), 'CALLBACK_REQUESTED', { agentId: MOCK_USER_IDS.maya }), at(1, '10:00'));
  const nathan = find('Nathan', 'Lau');
  callback(attempt(nathan, at(-4, '16:45'), 'CALLBACK_REQUESTED'), at(3, '11:00'));
  return next;
}

export function outreachMock(req: TransportRequest, user: CrmUser, clients: Client[]): TransportResponse {
  state ??= seed(clients);
  const db = state;
  const url = new URL(req.path, 'http://mock');
  const path = url.pathname.replace('/api/v1/outreach', '');
  const q = url.searchParams;
  const correlationId = req.headers['X-Correlation-ID'];
  const reply = (body: unknown, status = 200): TransportResponse => {
    save();
    return { status, headers: { 'x-correlation-id': correlationId }, body };
  };
  const problem = (status: number, code: string, detail: string, extra: Record<string, unknown> = {}) =>
    reply({ type: `https://api.scrooge.example/problems/${code}`, title: detail, detail, status, code, correlationId, ...extra }, status);
  if (path === '/me') return reply({ userId: user.id, role: user.role });
  if (user.role !== 'AGENT') return problem(403, 'operation-forbidden', 'This area is not available to your role');

  const now = Date.now();
  const today = sgDate(new Date(now));
  const visible = (clientId: string) => {
    const client = clients.find((c) => c.clientId === clientId);
    return client && client.lifecycle !== 'DELETED' && client.owningAgentId === user.id ? client : undefined;
  };
  const open = (clientId: string) => db.callbacks.find((c) => c.clientId === clientId && c.status === 'OPEN');

  if (req.method === 'GET' && path === '/me/summary') {
    const endOfToday = Date.parse(endOfSgDay(today));
    const monday = Date.parse(`${today}T00:00:00+08:00`) - ((new Date(`${today}T00:00:00Z`).getUTCDay() + 6) % 7) * DAY;
    const callbacksDueToday = db.callbacks.filter(
      (c) => c.agentId === user.id && c.status === 'OPEN' && Date.parse(c.dueAt) < endOfToday,
    ).length;
    const contacted = new Set(
      db.attempts.filter((a) => a.agentId === user.id && Date.parse(a.occurredAt) >= monday).map((a) => a.clientId),
    );
    return reply({ totals: { callbacksDueToday, contactedThisWeek: contacted.size } } satisfies T.AgentSummary);
  }

  if (req.method === 'GET' && path === '/queue') {
    const until = q.get('until') ?? endOfSgDay(today);
    const limit = Number(q.get('limit') ?? 100);
    if (!Number.isFinite(Date.parse(until))) return problem(400, 'invalid-request', 'until must be an ISO-8601 instant');
    if (!Number.isInteger(limit) || limit < 1 || limit > 200) return problem(400, 'invalid-request', 'limit must be from 1 to 200');
    const items: T.QueueItem[] = db.callbacks
      .filter((c) => c.agentId === user.id && c.status === 'OPEN' && Date.parse(c.dueAt) < Date.parse(until))
      .sort((a, b) => a.dueAt.localeCompare(b.dueAt))
      .slice(0, limit)
      .map((c) => {
        const overdue = Date.parse(c.dueAt) < now;
        return {
          itemId: `cb-${c.callbackId}`,
          kind: 'CALLBACK',
          client: { clientId: c.clientId },
          whyInQueue: overdue
            ? `Callback overdue since ${dayTime(c.dueAt)}`
            : sgDate(c.dueAt) === today
              ? `Callback due today at ${timeFormat.format(new Date(c.dueAt))}`
              : `Callback due ${dayTime(c.dueAt)}`,
          dueAt: c.dueAt,
          overdue,
        };
      });
    return reply({ items } satisfies T.QueueResponse);
  }

  const attempts = path.match(/^\/clients\/([^/]+)\/attempts$/);
  if (!attempts) return problem(404, 'not-found', 'Not found');
  const clientId = attempts[1];
  const client = visible(clientId);
  if (!client) return problem(404, 'client-not-found', 'Client not found');

  if (req.method === 'GET') {
    const page = Math.max(0, Number(q.get('page') ?? 0));
    const size = Math.min(100, Math.max(1, Number(q.get('size') ?? 20)));
    const rows = db.attempts
      .filter(
        (a) =>
          a.clientId === clientId &&
          (!q.get('outcome') || a.outcome === q.get('outcome')) &&
          (!q.get('channel') || a.channel === q.get('channel')) &&
          (!q.get('from') || Date.parse(a.occurredAt) >= Date.parse(q.get('from') as string)) &&
          (!q.get('to') || Date.parse(a.occurredAt) <= Date.parse(q.get('to') as string)),
      )
      .sort((a, b) => b.occurredAt.localeCompare(a.occurredAt))
      .map(({ clientId: _, ...a }) => a);
    const totalPages = Math.ceil(rows.length / size);
    return reply({
      items: rows.slice(page * size, (page + 1) * size),
      page: { page, size, totalElements: rows.length, totalPages, hasNext: page + 1 < totalPages, hasPrevious: page > 0 },
    } satisfies T.Page<T.Attempt>);
  }
  if (req.method !== 'POST') return problem(405, 'method-not-allowed', 'Method not allowed');

  const raw = (req.body ?? {}) as Record<string, unknown>;
  const unknown = Object.keys(raw).find((key) => !REQUEST_FIELDS.has(key));
  if (unknown) return problem(400, 'invalid-request', `Unknown field: ${unknown}`);
  const body = raw as unknown as T.LogAttemptRequest;
  const key = req.headers['Idempotency-Key'];
  if (!key) return problem(400, 'invalid-request', 'Idempotency-Key is required');
  const replayKey = `${user.id}:${key}`;
  const replay = replays.get(replayKey);
  if (replay)
    return replay.path === path && replay.body === JSON.stringify(body)
      ? reply(replay.response, 201)
      : problem(409, 'idempotency-key-reused', 'This request key was used for a different input');
  if (!body.direction || !body.channel || !body.purpose || !body.outcome)
    return problem(422, 'validation-failed', 'direction, channel, purpose and outcome are required');
  const occurredAt = body.occurredAt ?? new Date(now).toISOString();
  if (body.outcome === 'CALLBACK_REQUESTED') {
    const due = Date.parse(body.callbackAt ?? '');
    if (!Number.isFinite(due) || due <= now || due > now + MAX_CALLBACK_DAYS * DAY)
      return problem(422, 'validation-failed', `Choose a future callback within ${MAX_CALLBACK_DAYS} days`);
  }

  if (body.direction === 'OUTBOUND') {
    const closure = db.closures.find((c) => c.clientId === clientId);
    if (closure) {
      const message = `Client was closed to outreach on ${dayFormat.format(new Date(closure.closedAt))}`;
      return problem(422, 'contact-hard-block', 'This contact cannot be recorded as outbound', {
        violations: [{ code: 'CLOSED', message, availableFrom: null }],
      });
    }
    const outbound = db.attempts.filter((a) => a.clientId === clientId && a.direction === 'OUTBOUND');
    const violations: T.Violation[] = [];
    const cooldown = db.cooldowns[clientId];
    if (cooldown && now < Date.parse(cooldown))
      violations.push({
        code: 'COOLDOWN',
        message: `Said not interested recently; wait until ${dayFormat.format(new Date(cooldown))}`,
        availableFrom: cooldown,
      });
    const inWindow = outbound
      .map((a) => Date.parse(a.occurredAt))
      .filter((t) => t > now - ROLLING_WINDOW_DAYS * DAY)
      .sort((a, b) => a - b);
    if (inWindow.length >= ROLLING_LIMIT) {
      const from = new Date(inWindow[inWindow.length - ROLLING_LIMIT] + ROLLING_WINDOW_DAYS * DAY).toISOString();
      violations.push({
        code: 'ROLLING_LIMIT',
        message: `Contacted ${inWindow.length} times in the last ${ROLLING_WINDOW_DAYS} days; next possible ${dayFormat.format(new Date(from))}`,
        availableFrom: from,
      });
    }
    const todays = outbound.filter((a) => sgDate(a.occurredAt) === today).map((a) => a.occurredAt);
    if (todays.length > 0) {
      const latest = todays.sort().at(-1) as string;
      violations.push({
        code: 'DAILY_LIMIT',
        message: `Already contacted today at ${timeFormat.format(new Date(latest))}`,
        availableFrom: endOfSgDay(today),
      });
    }
    const acknowledged = new Set(body.acknowledgedViolations ?? []);
    if (violations.some((v) => !acknowledged.has(v.code)))
      return problem(409, 'contact-rule-violation', 'This contact breaks outreach rules', { violations });
  }

  const row: StoredAttempt = {
    attemptId: crypto.randomUUID(),
    clientId,
    occurredAt,
    recordedAt: new Date(now).toISOString(),
    agentId: user.id,
    direction: body.direction,
    channel: body.channel,
    purpose: body.purpose,
    outcome: body.outcome,
    durationSec: body.durationSec ?? null,
    notes: body.notes ?? null,
    callbackAt: body.outcome === 'CALLBACK_REQUESTED' ? (body.callbackAt ?? null) : null,
    ruleOverrides: body.acknowledgedViolations ?? [],
    backdated: false,
  };
  db.attempts.push(row);

  // A callback request replaces any open callback; any other contact made since it was asked for completes it.
  const current = open(clientId);
  let created: StoredCallback | undefined;
  let resolvedCallbackId: string | null = null;
  if (body.outcome === 'CALLBACK_REQUESTED') {
    if (current) {
      current.status = 'CANCELLED';
      resolvedCallbackId = current.callbackId;
    }
    created = {
      callbackId: crypto.randomUUID(),
      clientId,
      agentId: user.id,
      dueAt: body.callbackAt as string,
      requestedAt: occurredAt,
      status: 'OPEN',
    };
    db.callbacks.push(created);
  } else if (current && occurredAt >= current.requestedAt) {
    current.status = 'COMPLETED';
    resolvedCallbackId = current.callbackId;
  }
  let closure: T.LogAttemptResponse['effects']['closure'] = null;
  if (body.outcome === 'DO_NOT_CONTACT' && !db.closures.some((c) => c.clientId === clientId)) {
    const value = { closureId: crypto.randomUUID(), clientId, reason: 'DO_NOT_CONTACT' as const, closedAt: occurredAt };
    db.closures.push(value);
    closure = { closureId: value.closureId, reason: value.reason };
  }
  let cooldownUntil: string | null = null;
  if (body.outcome === 'NOT_INTERESTED') {
    cooldownUntil = new Date(Date.parse(occurredAt) + COOLDOWN_DAYS * DAY).toISOString();
    db.cooldowns[clientId] = cooldownUntil;
  }

  const name = `${client.firstName} ${client.lastName}`;
  const { clientId: _, ...attempt } = row;
  const response: T.LogAttemptResponse = {
    attempt,
    summary: created ? `Callback with ${name} scheduled for ${dayTime(created.dueAt)}` : `${label(body.outcome)} logged for ${name}`,
    effects: {
      callback: created ? { callbackId: created.callbackId, dueAt: created.dueAt } : null,
      resolvedCallbackId,
      closure,
      cooldownUntil,
      warnings: row.ruleOverrides.length ? [`Logged despite: ${row.ruleOverrides.join(', ')}`] : [],
    },
  };
  replays.set(replayKey, { path, body: JSON.stringify(body), response });
  return reply(response, 201);
}

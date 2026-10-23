import type { TransactionResponse } from '@/api/schema';
import type { TransportRequest, TransportResponse } from '@/api/http';
import type { AuditEvent, AuditOutcome, Client, ClientAuditRecord, ClientProfile, CrmUser, SourceService } from '@/api/types';
import { isNricFormat, maskNric, nricMismatch } from '@/lib/nric';
import { clientRecord, updateRecord } from './auditRecords';
import {
  createSeed,
  LEGAL_ENTITY,
  NEW_CHAT_TITLE,
  seedConnectors,
  type MockAccount,
  type MockChat,
  type MockConnector,
  type MockContextItem,
  type MockDb,
  type MockGeneratedDocument,
  type MockMeeting,
  type MockMessage,
} from './seed';

// In-browser stand-in for the three services. It applies the documented role,
// ownership, versioning, idempotency and conflict rules so every UI state can be
// exercised without Cognito or AWS. It is never loaded in gateway mode.

const STORAGE_KEY = 'precision-ledger-mock-db-v2';
export const MOCK_EMAIL_CODE = '24681357';
export const MOCK_RESET_CODE = '135790';

let db: MockDb = load();

/** A chat is named after its first question; the quick actions get short names of their own. */
function chatTitle(firstQuestion: string): string {
  const lower = firstQuestion.toLowerCase();
  if (lower.includes('meeting brief')) return 'Meeting brief';
  if (lower.includes('recent activity')) return 'Recent activity summary';
  if (lower.includes('follow-up') || lower.includes('follow up')) return 'Follow-up email draft';
  const oneLine = firstQuestion.replace(/\s+/g, ' ').trim();
  return oneLine.length > 48 ? `${oneLine.slice(0, 47)}…` : oneLine;
}

function load(): MockDb {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw) {
      const stored = JSON.parse(raw) as MockDb;
      // Add Feature 5 state to older demos without resetting the team's clients or sessions.
      const seed = createSeed();
      // Upgrade saved demos without resetting client edits, sessions, or deleted accounts.
      stored.transactions ??= [];
      const transactionIds = new Set(stored.transactions.map((transaction) => transaction.transactionId));
      stored.transactions.push(
        ...seed.transactions.filter(
          (transaction) =>
            !transactionIds.has(transaction.transactionId) &&
            stored.accounts.some(
              (account) => account.accountId === transaction.accountId && account.clientId === transaction.clientId && !account.deleted,
            ) &&
            stored.clients.some((client) => client.clientId === transaction.clientId && client.lifecycle !== 'DELETED'),
        ),
      );
      for (const account of stored.accounts) {
        if (stored.transactions.some((transaction) => transaction.accountId === account.accountId)) account.hasTransactionReferences = true;
      }

      const seededMeetings = seed.meetings;
      stored.meetings ??= seededMeetings;
      // Bring older saved demos up to date: add prep for clients they lack, backfill the client-specific
      // lines, and move a seeded meeting that has already passed to its fresh date so the list is never empty.
      for (const fresh of seededMeetings) {
        const saved = stored.meetings.find((m) => m.id === fresh.id);
        if (!saved) {
          stored.meetings.push(fresh);
          continue;
        }
        saved.talkingPoints ??= fresh.talkingPoints;
        saved.suggestedQuestions ??= fresh.suggestedQuestions;
        saved.followUp ??= fresh.followUp;
        saved.snapshotBuiltAt ??= fresh.snapshotBuiltAt;
        // Sources added since the demo was saved (Zoom, Drive), and the previews and links older ones lack.
        for (const freshItem of fresh.contextItems) {
          const savedItem = saved.contextItems.find((i) => i.id === freshItem.id);
          if (!savedItem) {
            saved.contextItems.push(freshItem);
            continue;
          }
          savedItem.detail ??= freshItem.detail;
          savedItem.sourceUrl ??= freshItem.sourceUrl;
        }
        if (new Date(saved.scheduledStart).getTime() <= Date.now()) {
          saved.scheduledStart = fresh.scheduledStart;
          saved.scheduledEnd = fresh.scheduledEnd;
          const event = saved.contextItems.find((i) => i.sourceKind === 'CALENDAR_EVENT');
          const freshEvent = fresh.contextItems.find((i) => i.sourceKind === 'CALENDAR_EVENT');
          if (event && freshEvent)
            Object.assign(event, { occurredAt: freshEvent.occurredAt, sourceUrl: freshEvent.sourceUrl, detail: freshEvent.detail });
        }
      }
      // Earlier versions kept one conversation per meeting; each becomes one chat in the new history.
      const legacy = (stored as { conversations?: Record<string, MockMessage[]> }).conversations;
      stored.chats ??= [];
      for (const [meetingId, messages] of Object.entries(legacy ?? {})) {
        if (messages.length === 0 || stored.chats.some((c) => c.meetingId === meetingId)) continue;
        stored.chats.push({
          id: crypto.randomUUID(),
          meetingId,
          title: chatTitle(messages[0].content),
          createdAt: messages[0].createdAt,
          updatedAt: messages[messages.length - 1].createdAt,
          archived: false,
          messages,
        });
      }
      delete (stored as { conversations?: unknown }).conversations;
      for (const fresh of seed.chats) {
        if (!stored.chats.some((c) => c.id === fresh.id)) stored.chats.push(fresh);
      }
      stored.generatedDocuments ??= [];
      stored.copilotEvents ??= [];
      stored.connectors ??= seedConnectors();
      for (const document of stored.generatedDocuments) {
        document.sources ??= structuredClone(stored.meetings.find((m) => m.id === document.meetingId)?.contextItems ?? []);
      }
      return stored;
    }
  } catch {
    /* fall through to a fresh seed */
  }
  return createSeed();
}

function persist() {
  localStorage.setItem(STORAGE_KEY, JSON.stringify(db));
}

export function resetMockDb() {
  db = createSeed();
  persist();
}

export function mockUsers(): CrmUser[] {
  return db.users;
}

export function mockOpenSession(userId: string): string {
  const sessionId = crypto.randomUUID();
  db.sessions[sessionId] = userId;
  persist();
  return `mock.${sessionId}`;
}

export function mockActivateUser(userId: string) {
  const user = db.users.find((u) => u.id === userId);
  if (user && user.status === 'PENDING') {
    user.status = 'ACTIVE';
    user.onboardingCompletedAt = new Date().toISOString();
    persist();
  }
}

class Problem {
  constructor(
    readonly status: number,
    readonly code: string,
    readonly title: string,
    readonly detail?: string,
    readonly errors?: Array<{ field: string; message: string }>,
  ) {}
}

const now = () => new Date().toISOString();
const ok = (body: unknown, status = 200): TransportResponse => ({ status, headers: {}, body });
const noContent = (): TransportResponse => ({ status: 204, headers: {}, body: undefined });

function audit(
  sourceService: SourceService,
  actor: CrmUser,
  action: string,
  outcome: AuditOutcome,
  refs: { userId?: string; clientId?: string; accountId?: string; reasonCode?: string },
  correlationId: string,
  record?: ClientAuditRecord,
) {
  const event: AuditEvent = {
    eventId: crypto.randomUUID(),
    sourceService,
    legalEntityId: LEGAL_ENTITY,
    actorId: actor.id,
    userId: refs.userId ?? null,
    clientId: refs.clientId ?? null,
    accountId: refs.accountId ?? null,
    action,
    outcome,
    reasonCode: refs.reasonCode ?? null,
    occurredAt: now(),
    correlationId,
  };
  db.audit.unshift(event);
  if (record) db.auditRecords[event.eventId] = { ...record, dateTime: event.occurredAt };
}

function authenticate(req: TransportRequest, allowPending = false): CrmUser {
  const header = req.headers.Authorization ?? '';
  const sessionId = header.startsWith('Bearer mock.') ? header.slice('Bearer mock.'.length) : null;
  const userId = sessionId ? db.sessions[sessionId] : undefined;
  const user = db.users.find((u) => u.id === userId);
  if (!user || user.status === 'DELETED' || user.status === 'DISABLED') {
    throw new Problem(401, 'SESSION_INVALID', 'Session is no longer valid', 'Your CRM session has ended. Sign in again to continue.');
  }
  if (user.status === 'PENDING' && !allowPending) {
    throw new Problem(403, 'FORBIDDEN', 'Onboarding incomplete', 'Finish onboarding before using the CRM.');
  }
  return user;
}

function currentSessionId(req: TransportRequest) {
  return (req.headers.Authorization ?? '').slice('Bearer mock.'.length);
}

const isAdmin = (u: CrmUser) => u.role === 'ADMIN' || u.role === 'ROOT_ADMIN';

function requireAdmin(user: CrmUser) {
  if (!isAdmin(user)) throw new Problem(403, 'FORBIDDEN', 'Not permitted', 'Only administrators can perform this action.');
}

function requireClientReader(user: CrmUser) {
  if (!['AGENT', 'ADMIN', 'ROOT_ADMIN'].includes(user.role))
    throw new Problem(403, 'forbidden', 'Not permitted', 'Client access is not permitted.');
}

function requireAgent(user: CrmUser) {
  if (user.role !== 'AGENT')
    throw new Problem(403, 'operation-forbidden', 'Not permitted', 'Client and account work is limited to Agents.');
}

/** Admins manage Agents; Root manages Admins and Agents; nobody administers themselves or root. */
function requireAdministers(actor: CrmUser, target: CrmUser) {
  requireAdmin(actor);
  if (target.id === actor.id)
    throw new Problem(403, 'FORBIDDEN', 'Not permitted', 'Administrative actions cannot target your own account.');
  if (target.role === 'ROOT_ADMIN')
    throw new Problem(403, 'FORBIDDEN', 'Not permitted', 'The root administrator cannot be managed through the API.');
  if (target.role === 'ADMIN' && actor.role !== 'ROOT_ADMIN')
    throw new Problem(403, 'FORBIDDEN', 'Not permitted', 'Only the root administrator manages other administrators.');
}

function findUser(id: string) {
  const user = db.users.find((u) => u.id === id && u.status !== 'DELETED');
  if (!user) throw new Problem(404, 'USER_NOT_FOUND', 'User not found');
  return user;
}

function withIdempotency(req: TransportRequest, actor: CrmUser, run: () => TransportResponse): TransportResponse {
  const key = req.headers['Idempotency-Key'];
  if (!key) throw new Problem(400, 'invalid-request', 'Missing Idempotency-Key', 'This action requires an Idempotency-Key header.');
  const scope = `${actor.id}:${key}`;
  const fingerprint = `${req.method} ${req.path} ${JSON.stringify(req.body ?? null)}`;
  const prior = db.idempotency[scope];
  if (prior) {
    if (prior.fingerprint !== fingerprint)
      throw new Problem(
        409,
        'idempotency-conflict',
        'Idempotency key reused',
        'This request key was already used for a different operation. Start the action again.',
      );
    return { status: prior.status, headers: {}, body: prior.body };
  }
  const response = run();
  db.idempotency[scope] = { fingerprint, status: response.status, body: response.body };
  return response;
}

const command = (status: 'ACCEPTED' | 'COMPLETED' = 'COMPLETED') => ok({ commandId: crypto.randomUUID(), status }, 202);

function page<T>(items: T[], pageParam: string | null, sizeParam: string | null) {
  const p = Math.max(0, Number(pageParam ?? 0) || 0);
  const size = Number(sizeParam ?? 20) || 20;
  if (size < 1 || size > 100) throw new Problem(400, 'invalid-request', 'Invalid page size', 'Page size must be between 1 and 100.');
  return { slice: items.slice(p * size, p * size + size), page: p, size, total: items.length };
}

function clientPageMeta(p: number, size: number, total: number) {
  const totalPages = Math.max(1, Math.ceil(total / size));
  return { page: p, size, totalElements: total, totalPages, hasNext: p + 1 < totalPages, hasPrevious: p > 0 };
}

function normalizeEmail(email: string) {
  return email.trim().toLowerCase();
}

function validateClient(body: Partial<ClientProfile>): ClientProfile {
  const errors: Array<{ field: string; message: string }> = [];
  const text = (field: keyof ClientProfile, min: number, max: number) => {
    const value = String(body[field] ?? '').trim();
    if (value.length < min || value.length > max) errors.push({ field, message: `Must be ${min}–${max} characters.` });
    return value;
  };
  const profile = {
    firstName: text('firstName', 2, 50),
    lastName: text('lastName', 2, 50),
    dateOfBirth: String(body.dateOfBirth ?? ''),
    gender: String(body.gender ?? ''),
    email: normalizeEmail(String(body.email ?? '')),
    phoneNumber: String(body.phoneNumber ?? '').replace(/\s+/g, ''),
    address: text('address', 5, 100),
    city: text('city', 2, 50),
    state: String(body.state ?? '').trim(),
    country: String(body.country ?? '').trim(),
    postalCode: String(body.postalCode ?? '').trim(),
  };
  for (const field of ['firstName', 'lastName'] as const) {
    if (!errors.some((e) => e.field === field) && !/^[\p{L}\p{M}]+(?: [\p{L}\p{M}]+)*$/u.test(profile[field]))
      errors.push({ field, message: 'Use only letters and single spaces.' });
  }
  const dob = new Date(profile.dateOfBirth);
  const age = (Date.now() - dob.getTime()) / (365.25 * 24 * 3600 * 1000);
  if (Number.isNaN(dob.getTime()) || age < 18 || age > 100)
    errors.push({ field: 'dateOfBirth', message: 'Client must be between 18 and 100 years old.' });
  if (!['Male', 'Female', 'Non-binary', 'prefer not to say'].includes(profile.gender))
    errors.push({ field: 'gender', message: 'Select a gender option.' });
  if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(profile.email)) errors.push({ field: 'email', message: 'Enter a valid email address.' });
  if (!/^\+\d{10,15}$/.test(profile.phoneNumber))
    errors.push({ field: 'phoneNumber', message: 'Use country-code form with 10–15 digits, e.g. +6581234567.' });
  if (profile.state !== 'Singapore') errors.push({ field: 'state', message: 'State must be Singapore for this deployment.' });
  if (profile.country !== 'Singapore') errors.push({ field: 'country', message: 'Country must be Singapore for this deployment.' });
  if (!/^\d{6}$/.test(profile.postalCode)) errors.push({ field: 'postalCode', message: 'Singapore postal codes are six digits.' });
  if (errors.length) throw new Problem(400, 'validation-error', 'Validation failed', 'Some fields need attention.', errors);
  return profile;
}

function ensureUniqueContact(profile: ClientProfile, exceptId?: string) {
  const clash = db.clients.find(
    (c) => c.clientId !== exceptId && c.lifecycle !== 'DELETED' && (c.email === profile.email || c.phoneNumber === profile.phoneNumber),
  );
  if (clash) {
    const field = clash.email === profile.email ? 'email' : 'phone number';
    throw new Problem(
      409,
      'resource-conflict',
      'Duplicate contact detail',
      `Another client in this legal entity already uses this ${field}.`,
    );
  }
}

function accessibleClient(actor: CrmUser, clientId: string): Client {
  const client = db.clients.find((c) => c.clientId === clientId);
  if (
    !client ||
    client.lifecycle === 'DELETED' ||
    (actor.role === 'AGENT' && client.owningAgentId !== actor.id) ||
    client.legalEntityId !== LEGAL_ENTITY
  ) {
    throw new Problem(404, 'client-not-found', 'Client unavailable', 'This client record is unavailable.');
  }
  return client;
}

function activeAccounts(clientId: string): MockAccount[] {
  return db.accounts.filter((a) => a.clientId === clientId && !a.deleted);
}

function publicAccount(a: MockAccount) {
  const { deleted: _deleted, hasTransactionReferences: _tx, ...account } = a;
  return account;
}

function checkVersion(client: Client, version: unknown) {
  if (typeof version !== 'number' || version !== client.recordVersion) {
    throw new Problem(
      409,
      'stale-version',
      'Profile changed',
      'Another request changed this client after you loaded it. Reload and review before saving.',
    );
  }
}

type Handler = (req: TransportRequest, params: string[], query: URLSearchParams) => TransportResponse;
const routes: Array<[string, RegExp, Handler]> = [];
const route = (method: string, pattern: string, handler: Handler) =>
  routes.push([method, new RegExp(`^${pattern.replace(/:id/g, '([^/]+)')}$`), handler]);

// ---------- User Management ----------

route('GET', '/api/v1/me', (req) => ok(authenticate(req)));

route('PATCH', '/api/v1/me', (req) => {
  const user = authenticate(req);
  return withIdempotency(req, user, () => {
    const { firstName, lastName } = req.body as { firstName: string; lastName: string };
    if (!firstName?.trim() || !lastName?.trim()) throw new Problem(400, 'validation-error', 'Name is required');
    Object.assign(user, { firstName: firstName.trim(), lastName: lastName.trim() });
    audit('USER_MANAGEMENT', user, 'USER_NAME_UPDATED', 'SUCCEEDED', { userId: user.id }, req.headers['X-Correlation-ID']);
    return ok(user);
  });
});

route('POST', '/api/v1/me/onboarding-completions', (req) => {
  const user = authenticate(req, true);
  return withIdempotency(req, user, () => {
    mockActivateUser(user.id);
    audit('USER_MANAGEMENT', user, 'ONBOARDING_COMPLETED', 'SUCCEEDED', { userId: user.id }, req.headers['X-Correlation-ID']);
    return ok(user);
  });
});

route('POST', '/api/v1/me/logout', (req) => {
  const user = authenticate(req);
  delete db.sessions[currentSessionId(req)];
  audit('USER_MANAGEMENT', user, 'SESSION_LOGGED_OUT', 'SUCCEEDED', { userId: user.id }, req.headers['X-Correlation-ID']);
  return noContent();
});

route('POST', '/api/v1/me/password-changes', (req) => {
  const user = authenticate(req);
  const { newPassword } = (req.body ?? {}) as { newPassword?: string };
  if (!newPassword || newPassword.length < 12)
    throw new Problem(400, 'validation-error', 'Password too short', 'Use at least 12 characters.', [
      { field: 'newPassword', message: 'Use at least 12 characters.' },
    ]);
  for (const [sid, uid] of Object.entries(db.sessions)) if (uid === user.id) delete db.sessions[sid];
  audit('USER_MANAGEMENT', user, 'PASSWORD_CHANGED', 'SUCCEEDED', { userId: user.id }, req.headers['X-Correlation-ID']);
  return noContent();
});

route('POST', '/api/v1/me/credential-transition-completions', (req) => {
  authenticate(req);
  return noContent();
});

route('POST', '/api/v1/me/mfa-recovery-completions', (req) => {
  authenticate(req);
  return noContent();
});

route('POST', '/api/v1/password-reset-requests', () => ok(undefined, 202));

route('POST', '/api/v1/password-reset-completions', (req) => {
  const { code } = (req.body ?? {}) as { code?: string };
  if (code !== MOCK_RESET_CODE)
    throw new Problem(409, 'RESET_CODE_INVALID', 'Reset code invalid', 'This reset code is invalid or has expired. Request a new code.');
  return noContent();
});

route('GET', '/api/v1/users', (req, _p, q) => {
  requireAdmin(authenticate(req));
  const visible = db.users
    .filter((u) => u.status !== 'DELETED')
    .sort((a, b) => a.lastName.localeCompare(b.lastName) || a.firstName.localeCompare(b.firstName) || a.id.localeCompare(b.id));
  const { slice, page: p, size, total } = page(visible, q.get('page'), q.get('size'));
  return ok({ items: slice, page: p, size, totalItems: total });
});

route('POST', '/api/v1/users', (req) => {
  const actor = authenticate(req);
  requireAdmin(actor);
  return withIdempotency(req, actor, () => {
    const body = req.body as { firstName: string; lastName: string; email: string; role: 'AGENT' | 'ADMIN' };
    const errors: Array<{ field: string; message: string }> = [];
    if (!body.firstName?.trim()) errors.push({ field: 'firstName', message: 'First name is required.' });
    if (!body.lastName?.trim()) errors.push({ field: 'lastName', message: 'Last name is required.' });
    if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(body.email ?? '')) errors.push({ field: 'email', message: 'Enter a valid email address.' });
    if (errors.length) throw new Problem(400, 'validation-error', 'Validation failed', undefined, errors);
    if (body.role === 'ADMIN' && actor.role !== 'ROOT_ADMIN')
      throw new Problem(403, 'FORBIDDEN', 'Not permitted', 'Only the root administrator can invite administrators.');
    if (db.users.some((u) => u.email.toLowerCase() === body.email.trim().toLowerCase()))
      throw new Problem(409, 'EMAIL_UNAVAILABLE', 'Email unavailable', 'This email cannot be assigned. Use a different address.');
    const user: CrmUser = {
      id: crypto.randomUUID(),
      firstName: body.firstName.trim(),
      lastName: body.lastName.trim(),
      email: body.email.trim().toLowerCase(),
      role: body.role,
      status: 'PENDING',
      createdAt: now(),
      onboardingCompletedAt: null,
    };
    db.users.push(user);
    audit('USER_MANAGEMENT', actor, 'USER_INVITED', 'SUCCEEDED', { userId: user.id }, req.headers['X-Correlation-ID']);
    return command('ACCEPTED');
  });
});

route('GET', '/api/v1/users/:id', (req, [id]) => {
  const actor = authenticate(req);
  if (!isAdmin(actor) && actor.id !== id) throw new Problem(403, 'FORBIDDEN', 'Not permitted');
  return ok(findUser(id));
});

route('PATCH', '/api/v1/users/:id', (req, [id]) => {
  const actor = authenticate(req);
  const target = findUser(id);
  requireAdministers(actor, target);
  return withIdempotency(req, actor, () => {
    const { firstName, lastName } = req.body as { firstName: string; lastName: string };
    if (!firstName?.trim() || !lastName?.trim()) throw new Problem(400, 'validation-error', 'Name is required');
    Object.assign(target, { firstName: firstName.trim(), lastName: lastName.trim() });
    audit('USER_MANAGEMENT', actor, 'USER_NAME_UPDATED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
    return ok(target);
  });
});

route('DELETE', '/api/v1/users/:id', (req, [id]) => {
  const actor = authenticate(req);
  const target = findUser(id);
  requireAdministers(actor, target);
  return withIdempotency(req, actor, () => {
    target.status = 'DELETED';
    for (const [sid, uid] of Object.entries(db.sessions)) if (uid === id) delete db.sessions[sid];
    audit('USER_MANAGEMENT', actor, 'USER_DELETED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
    return command();
  });
});

route('POST', '/api/v1/users/:id/invitation-resends', (req, [id]) => {
  const actor = authenticate(req);
  const target = findUser(id);
  requireAdministers(actor, target);
  return withIdempotency(req, actor, () => {
    if (target.status !== 'PENDING')
      throw new Problem(409, 'USER_NOT_PENDING', 'No pending invitation', 'This user has already completed onboarding.');
    audit('USER_MANAGEMENT', actor, 'USER_INVITE_RESENT', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
    return command('ACCEPTED');
  });
});

route('POST', '/api/v1/users/:id/disable', (req, [id]) => {
  const actor = authenticate(req);
  const target = findUser(id);
  requireAdministers(actor, target);
  return withIdempotency(req, actor, () => {
    if (target.status !== 'ACTIVE') throw new Problem(409, 'USER_STATUS_CONFLICT', 'Cannot disable', 'Only active users can be disabled.');
    target.status = 'DISABLED';
    for (const [sid, uid] of Object.entries(db.sessions)) if (uid === id) delete db.sessions[sid];
    audit('USER_MANAGEMENT', actor, 'USER_DISABLED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
    return command();
  });
});

route('POST', '/api/v1/users/:id/enable', (req, [id]) => {
  const actor = authenticate(req);
  const target = findUser(id);
  requireAdministers(actor, target);
  return withIdempotency(req, actor, () => {
    if (target.status !== 'DISABLED')
      throw new Problem(409, 'USER_STATUS_CONFLICT', 'Cannot enable', 'Only disabled users can be re-enabled.');
    target.status = 'ACTIVE';
    audit('USER_MANAGEMENT', actor, 'USER_ENABLED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
    return command();
  });
});

route('POST', '/api/v1/users/:id/password-resets', (req, [id]) => {
  const actor = authenticate(req);
  const target = findUser(id);
  requireAdministers(actor, target);
  return withIdempotency(req, actor, () => {
    if (target.status !== 'ACTIVE') throw new Problem(409, 'USER_STATUS_CONFLICT', 'Cannot reset', 'Password reset needs an active user.');
    audit('USER_MANAGEMENT', actor, 'PASSWORD_RESET_INITIATED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
    return command('ACCEPTED');
  });
});

route('POST', '/api/v1/users/:id/mfa-recoveries', (req, [id]) => {
  const actor = authenticate(req);
  const target = findUser(id);
  requireAdministers(actor, target);
  return withIdempotency(req, actor, () => {
    const { verificationReference } = (req.body ?? {}) as { verificationReference?: string };
    if (!verificationReference?.trim())
      throw new Problem(400, 'validation-error', 'Reference required', undefined, [
        { field: 'verificationReference', message: 'Record the identity-verification reference.' },
      ]);
    audit('USER_MANAGEMENT', actor, 'MFA_RECOVERY_STARTED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
    return command('ACCEPTED');
  });
});

route('POST', '/api/v1/users/:id/email-change-requests', (req, [id]) => {
  const actor = authenticate(req);
  const target = findUser(id);
  if (!(actor.role === 'ROOT_ADMIN' && target.id === actor.id)) requireAdministers(actor, target);
  return withIdempotency(req, actor, () => {
    const { email } = (req.body ?? {}) as { email?: string };
    const normalized = (email ?? '').trim().toLowerCase();
    if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(normalized))
      throw new Problem(400, 'validation-error', 'Invalid email', undefined, [{ field: 'email', message: 'Enter a valid email address.' }]);
    if (db.users.some((u) => u.email === normalized))
      throw new Problem(409, 'EMAIL_UNAVAILABLE', 'Email unavailable', 'This email cannot be assigned. Use a different address.');
    const requestId = crypto.randomUUID();
    const expiresAt = new Date(Date.now() + 15 * 60 * 1000).toISOString();
    db.emailChanges[requestId] = { userId: id, email: normalized, code: MOCK_EMAIL_CODE, expiresAt, status: 'PENDING' };
    audit('USER_MANAGEMENT', actor, 'EMAIL_CHANGE_REQUESTED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
    return ok({ requestId, status: 'PENDING', expiresAt }, 202);
  });
});

route('POST', '/api/v1/users/:id/email-change-requests/:id/verifications', (req, [id, requestId]) => {
  const actor = authenticate(req);
  // Mirrors User Management: only the target user's own session may redeem the code.
  if (actor.id !== id)
    throw new Problem(401, 'SESSION_INVALID', 'Session is no longer valid', 'Your CRM session has ended. Sign in again to continue.');
  const change = db.emailChanges[requestId];
  if (!change || change.userId !== id) throw new Problem(404, 'USER_NOT_FOUND', 'Request not found');
  const { code } = (req.body ?? {}) as { code?: string };
  if (change.status !== 'PENDING' || new Date(change.expiresAt) < new Date() || code !== change.code) {
    throw new Problem(409, 'EMAIL_CHANGE_CODE_INVALID', 'Code invalid', 'This verification code is invalid, used or expired.');
  }
  change.status = 'COMPLETED';
  findUser(id).email = change.email;
  audit('USER_MANAGEMENT', actor, 'EMAIL_CHANGE_VERIFIED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
  return ok({ requestId, status: 'COMPLETED', expiresAt: change.expiresAt }, 202);
});

function requireRoot(actor: CrmUser) {
  if (actor.role !== 'ROOT_ADMIN')
    throw new Problem(403, 'FORBIDDEN', 'Not permitted', 'Only the root administrator can manage promotions.');
}

const assignedClients = (agentId: string) => db.clients.filter((c) => c.owningAgentId === agentId && c.lifecycle !== 'DELETED').length;

route('POST', '/api/v1/users/:id/promotion-transitions', (req, [id]) => {
  const actor = authenticate(req);
  requireRoot(actor);
  const target = findUser(id);
  return withIdempotency(req, actor, () => {
    if (target.role !== 'AGENT' || target.status !== 'ACTIVE')
      throw new Problem(409, 'PROMOTION_NOT_ALLOWED', 'Cannot promote', 'Only active Agents can be promoted.');
    const transitionId = crypto.randomUUID();
    const status = assignedClients(id) > 0 ? 'BLOCKED' : 'READY';
    db.promotions[transitionId] = { userId: id, status };
    audit('USER_MANAGEMENT', actor, 'PROMOTION_STARTED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
    return ok({ transitionId, status }, 202);
  });
});

route('POST', '/api/v1/users/:id/promotion-transitions/:id/complete', (req, [id, transitionId]) => {
  const actor = authenticate(req);
  requireRoot(actor);
  const transition = db.promotions[transitionId];
  if (!transition || transition.userId !== id) throw new Problem(404, 'USER_NOT_FOUND', 'Transition not found');
  return withIdempotency(req, actor, () => {
    if (transition.status === 'CANCELLED')
      throw new Problem(409, 'PROMOTION_CANCELLED', 'Transition cancelled', 'This promotion was cancelled. Start a new one.');
    const remaining = assignedClients(id);
    if (remaining > 0) {
      transition.status = 'BLOCKED';
      throw new Problem(
        409,
        'CLIENT_ASSIGNMENTS_REMAIN',
        'Client assignments remain',
        `This Agent still owns ${remaining} client record(s). Hand them over before completing the promotion.`,
      );
    }
    transition.status = 'COMPLETED';
    findUser(id).role = 'ADMIN';
    audit('USER_MANAGEMENT', actor, 'PROMOTION_COMPLETED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
    return ok({ transitionId, status: 'COMPLETED' });
  });
});

route('DELETE', '/api/v1/users/:id/promotion-transitions/:id', (req, [id, transitionId]) => {
  const actor = authenticate(req);
  requireRoot(actor);
  const transition = db.promotions[transitionId];
  if (!transition || transition.userId !== id) throw new Problem(404, 'USER_NOT_FOUND', 'Transition not found');
  if (transition.status === 'COMPLETED')
    throw new Problem(409, 'PROMOTION_COMPLETED', 'Already completed', 'A completed promotion cannot be cancelled.');
  transition.status = 'CANCELLED';
  audit('USER_MANAGEMENT', actor, 'PROMOTION_CANCELLED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
  return ok({ transitionId, status: 'CANCELLED' });
});

route('GET', '/api/v1/audit-events', (req, _p, q) => {
  requireAdmin(authenticate(req));
  const { slice, page: p, size, total } = page(db.audit, q.get('page'), q.get('size'));
  return ok({ items: slice, page: p, size, totalItems: total });
});

route('GET', '/api/v1/audit-events/:id', (req, [id]) => {
  requireAdmin(authenticate(req));
  const event = db.audit.find((e) => e.eventId === id);
  if (!event) throw new Problem(404, 'USER_NOT_FOUND', 'Event not found');
  return ok(event);
});

// ---------- Client Management ----------

route('GET', '/api/v1/clients', (req, _p, q) => {
  const actor = authenticate(req);
  requireClientReader(actor);
  const lifecycle = q.get('lifecycle');
  const verification = q.get('verificationStatus');
  const search = (q.get('search') ?? '').trim().toLowerCase();
  if (lifecycle === 'DELETED') throw new Problem(400, 'invalid-request', 'Invalid filter', 'Deleted clients cannot be listed.');
  if (search.length > 100) throw new Problem(400, 'invalid-request', 'Search too long', 'Search is limited to 100 characters.');
  const items = db.clients
    .filter(
      (c) => c.legalEntityId === LEGAL_ENTITY && (actor.role !== 'AGENT' || c.owningAgentId === actor.id) && c.lifecycle !== 'DELETED',
    )
    .filter((c) => !lifecycle || c.lifecycle === lifecycle)
    .filter((c) => !verification || c.verificationStatus === verification)
    .filter(
      (c) =>
        !search ||
        `${c.firstName} ${c.lastName}`.toLowerCase().includes(search) ||
        c.email.includes(search) ||
        c.phoneNumber.includes(search),
    )
    .sort((a, b) => b.createdAt.localeCompare(a.createdAt) || a.clientId.localeCompare(b.clientId));
  const { slice, page: p, size, total } = page(items, q.get('page'), q.get('size'));
  return ok({ items: slice, page: clientPageMeta(p, size, total) });
});

route('POST', '/api/v1/clients', (req) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const profile = validateClient(req.body as Partial<ClientProfile>);
  ensureUniqueContact(profile);
  const client: Client = {
    ...profile,
    clientId: crypto.randomUUID(),
    legalEntityId: LEGAL_ENTITY,
    owningAgentId: actor.id,
    lifecycle: 'INACTIVE',
    verificationStatus: 'UNVERIFIED',
    verificationFailureReason: null,
    nricMasked: null,
    recordVersion: 1,
    createdAt: now(),
    updatedAt: now(),
  };
  db.clients.push(client);
  audit(
    'CLIENT_MANAGEMENT',
    actor,
    'CLIENT_CREATED',
    'SUCCEEDED',
    { clientId: client.clientId },
    req.headers['X-Correlation-ID'],
    clientRecord('CREATE', client.clientId, actor.id, now()),
  );
  return ok(client, 201);
});

route('GET', '/api/v1/clients/:id', (req, [id]) => {
  const actor = authenticate(req);
  requireClientReader(actor);
  const client = accessibleClient(actor, id);
  audit(
    'CLIENT_MANAGEMENT',
    actor,
    'CLIENT_READ',
    'SUCCEEDED',
    { clientId: id },
    req.headers['X-Correlation-ID'],
    clientRecord('READ', id, actor.id, now()),
  );
  return ok(client);
});

route('PUT', '/api/v1/clients/:id', (req, [id]) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const client = accessibleClient(actor, id);
  const body = req.body as Partial<ClientProfile> & { recordVersion?: number };
  checkVersion(client, body.recordVersion);
  const profile = validateClient(body);
  ensureUniqueContact(profile, id);
  const changes = (Object.keys(profile) as Array<keyof ClientProfile>)
    .filter((k) => client[k] !== profile[k])
    .map((k) => ({ attribute: k, before: client[k], after: profile[k] }));
  if (changes.length > 0) {
    Object.assign(client, profile, { recordVersion: client.recordVersion + 1, updatedAt: now() });
    audit(
      'CLIENT_MANAGEMENT',
      actor,
      'CLIENT_UPDATED',
      'SUCCEEDED',
      { clientId: id },
      req.headers['X-Correlation-ID'],
      updateRecord(changes, id, actor.id, now()),
    );
  }
  return ok(client);
});

route('POST', '/api/v1/clients/:id/verify', (req, [id]) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const client = accessibleClient(actor, id);
  const { nric = '', profileVersion } = (req.body ?? {}) as { nric?: string; profileVersion?: number };
  if (!isNricFormat(nric))
    throw new Problem(400, 'validation-error', 'Request validation failed', undefined, [
      { field: 'nric', message: 'nric must be S or T, seven digits and a check letter' },
    ]);
  checkVersion(client, profileVersion);
  if (client.verificationStatus === 'APPROVED')
    throw new Problem(409, 'resource-conflict', 'Already verified', 'This client is already approved.');
  const reason = nricMismatch(nric, client.dateOfBirth);
  const before = { status: client.verificationStatus, lifecycle: client.lifecycle, nric: client.nricMasked ?? '' };
  Object.assign(client, {
    verificationStatus: reason ? 'REJECTED' : 'APPROVED',
    verificationFailureReason: reason,
    nricMasked: maskNric(nric),
    lifecycle: reason ? 'INACTIVE' : 'ACTIVE',
    recordVersion: client.recordVersion + 1,
    updatedAt: now(),
  });
  audit(
    'CLIENT_MANAGEMENT',
    actor,
    'CLIENT_VERIFIED',
    reason ? 'FAILED' : 'SUCCEEDED',
    { clientId: id, reasonCode: reason ?? undefined },
    req.headers['X-Correlation-ID'],
    updateRecord(
      [
        { attribute: 'Verification Status', before: before.status, after: client.verificationStatus },
        { attribute: 'Lifecycle', before: before.lifecycle, after: client.lifecycle },
        { attribute: 'NRIC', before: before.nric, after: client.nricMasked ?? '' },
      ],
      id,
      actor.id,
      now(),
      reason,
    ),
  );
  return ok(client);
});

route('DELETE', '/api/v1/clients/:id', (req, [id]) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const client = accessibleClient(actor, id);
  if (client.lifecycle !== 'ACTIVE')
    throw new Problem(409, 'resource-conflict', 'Client not active', 'Only active clients can be deleted.');
  const linked = activeAccounts(id).length;
  if (linked > 0)
    throw new Problem(
      409,
      'resource-conflict',
      'Linked accounts exist',
      `This client still has ${linked} active account record(s). Delete them before deleting the client.`,
    );
  Object.assign(client, { lifecycle: 'DELETED', updatedAt: now() });
  audit(
    'CLIENT_MANAGEMENT',
    actor,
    'CLIENT_DELETED',
    'SUCCEEDED',
    { clientId: id },
    req.headers['X-Correlation-ID'],
    clientRecord('DELETE', id, actor.id, now()),
  );
  return noContent();
});

const activityAction: Record<string, string> = {
  CLIENT_CREATED: 'CREATE',
  CLIENT_UPDATED: 'UPDATE',
  CLIENT_VERIFIED: 'VERIFY',
  CLIENT_DELETED: 'DELETE',
  CLIENT_READ: 'READ',
};
const activityDescription: Record<string, string> = {
  CREATE: 'Created client profile',
  UPDATE: 'Updated client profile',
  VERIFY: 'Verified client onboarding',
  DELETE: 'Deleted client profile',
  READ: 'Viewed client profile',
};

route('GET', '/api/v1/clients/:id/activity', (req, [id], q) => {
  const actor = authenticate(req);
  requireClientReader(actor);
  accessibleClient(actor, id);
  const items = db.audit
    .filter((e) => e.sourceService === 'CLIENT_MANAGEMENT' && e.clientId === id && activityAction[e.action])
    .map((e) => {
      const action = activityAction[e.action];
      return {
        eventId: e.eventId,
        clientId: id,
        actorId: e.actorId,
        action,
        outcome: e.outcome === 'SUCCEEDED' ? 'SUCCESS' : e.outcome,
        description: activityDescription[action],
        occurredAt: e.occurredAt,
        correlationId: e.correlationId,
        auditRecord: db.auditRecords[e.eventId] ?? null,
      };
    });
  const { slice, page: p, size, total } = page(items, q.get('page'), q.get('size'));
  return ok({ items: slice, page: clientPageMeta(p, size, total) });
});

route('GET', '/api/v1/audit-records/:id', (req, [id]) => {
  requireAdmin(authenticate(req));
  const record = db.auditRecords[id];
  if (!record) throw new Problem(404, 'audit-record-not-found', 'Not Found', 'Audit record was not found');
  return ok(record);
});

// ---------- Transaction history ----------

function transactionUnavailable(): never {
  throw new Problem(404, 'resource-unavailable', 'Transaction unavailable', 'The requested transaction resource is not available.');
}

function authorizeTransactionClient(req: TransportRequest, clientId: string) {
  const actor = authenticate(req);
  requireClientReader(actor);
  try {
    accessibleClient(actor, clientId);
  } catch {
    transactionUnavailable();
  }
}

function transactionPage(items: TransactionResponse[], query: URLSearchParams) {
  const invalid = (detail: string): never => {
    throw new Problem(400, 'invalid-request', 'Invalid transaction query', detail);
  };
  const p = Number(query.get('page') ?? 0);
  const size = Number(query.get('size') ?? 50);
  if (!Number.isInteger(p) || p < 0) invalid('Page must be a nonnegative integer.');
  if (!Number.isInteger(size) || size < 1 || size > 100) invalid('Page size must be between 1 and 100.');
  const status = query.get('status');
  const type = query.get('type');
  if (status && !['COMPLETED', 'PENDING', 'FAILED'].includes(status)) invalid('Unsupported transaction status.');
  if (type && !['DEPOSIT', 'WITHDRAWAL'].includes(type)) invalid('Unsupported transaction type.');
  const [field, direction = 'desc', ...extra] = (query.get('sort') || 'occurredAt,desc').split(',').map((value) => value.trim());
  if (field !== 'occurredAt' || (direction && !['asc', 'desc'].includes(direction.toLowerCase())) || extra.length)
    invalid('Sort must use occurredAt,asc or occurredAt,desc.');
  const from = query.has('from') ? Date.parse(query.get('from')!) : -Infinity;
  const to = query.has('to') ? Date.parse(query.get('to')!) : Infinity;
  if (Number.isNaN(from) || Number.isNaN(to) || to < from) invalid('Provide a valid date range.');
  const transactionId = query.get('transactionId');
  if (transactionId && !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(transactionId))
    invalid('Transaction ID must be a UUID.');
  const filtered = items
    .filter(
      (transaction) =>
        (!status || transaction.status === status) &&
        (!type || transaction.type === type) &&
        (!transactionId || transaction.transactionId.toLowerCase() === transactionId.toLowerCase()) &&
        Date.parse(transaction.occurredAt) >= from &&
        Date.parse(transaction.occurredAt) <= to,
    )
    .sort((left, right) => {
      const order = Date.parse(left.occurredAt) - Date.parse(right.occurredAt) || left.transactionId.localeCompare(right.transactionId);
      return direction.toLowerCase() === 'asc' ? order : -order;
    });
  const totalPages = Math.ceil(filtered.length / size);
  return ok({
    items: filtered.slice(p * size, (p + 1) * size),
    page: {
      page: p,
      size,
      totalElements: filtered.length,
      totalPages,
      hasNext: p + 1 < totalPages,
      hasPrevious: p > 0,
    },
  });
}

route('GET', '/api/v1/clients/:id/transactions', (req, [id], query) => {
  authorizeTransactionClient(req, id);
  return transactionPage(
    db.transactions.filter((transaction) => transaction.clientId === id),
    query,
  );
});

route('GET', '/api/v1/accounts/:id/transactions', (req, [id], query) => {
  const actor = authenticate(req);
  requireClientReader(actor);
  // Soft-deleted accounts retain readable history while their client remains accessible.
  const account = db.accounts.find((candidate) => candidate.accountId === id);
  if (!account) transactionUnavailable();
  authorizeTransactionClient(req, account.clientId);
  return transactionPage(
    db.transactions.filter((transaction) => transaction.accountId === id && transaction.clientId === account.clientId),
    query,
  );
});

route('GET', '/api/v1/transactions/:id', (req, [id]) => {
  requireClientReader(authenticate(req));
  const transaction = db.transactions.find((candidate) => candidate.transactionId === id);
  if (!transaction) transactionUnavailable();
  authorizeTransactionClient(req, transaction.clientId);
  const account = db.accounts.find(
    (candidate) => candidate.accountId === transaction.accountId && candidate.clientId === transaction.clientId,
  );
  if (!account) transactionUnavailable();
  return ok(transaction);
});

// ---------- Account Management ----------

route('GET', '/api/v1/clients/:id/accounts', (req, [id], q) => {
  const actor = authenticate(req);
  requireClientReader(actor);
  accessibleClient(actor, id);
  const items = activeAccounts(id)
    .sort((a, b) => b.createdAt.localeCompare(a.createdAt))
    .map(publicAccount);
  const { slice, page: p, size, total } = page(items, q.get('page'), q.get('size'));
  return ok({ items: slice, page: p, size, totalElements: total, totalPages: Math.max(1, Math.ceil(total / size)) });
});

route('GET', '/api/v1/accounts/:id', (req, [id]) => {
  const actor = authenticate(req);
  requireClientReader(actor);
  const account = db.accounts.find((a) => a.accountId === id && !a.deleted);
  if (!account) throw new Problem(404, 'resource-unavailable', 'Account unavailable', 'This account record is unavailable.');
  try {
    accessibleClient(actor, account.clientId);
  } catch {
    throw new Problem(404, 'resource-unavailable', 'Account unavailable', 'This account record is unavailable.');
  }
  return ok(publicAccount(account));
});

route('POST', '/api/v1/accounts', (req) => {
  const actor = authenticate(req);
  requireAgent(actor);
  return withIdempotency(req, actor, () => {
    const body = req.body as Record<string, unknown>;
    const errors: Array<{ field: string; message: string }> = [];
    if (!['Savings', 'Checking', 'Business'].includes(String(body.accountType)))
      errors.push({ field: 'accountType', message: 'must be Savings, Checking or Business' });
    if (!['Active', 'Inactive', 'Pending'].includes(String(body.accountStatus)))
      errors.push({ field: 'accountStatus', message: 'must be Active, Inactive or Pending' });
    if (typeof body.openingDate !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(body.openingDate))
      errors.push({ field: 'openingDate', message: 'Opening date is required.' });
    if (typeof body.initialDeposit !== 'number' || body.initialDeposit < 0 || !/^\d{1,15}(\.\d{1,4})?$/.test(String(body.initialDeposit)))
      errors.push({ field: 'initialDeposit', message: 'Zero or more, up to 4 decimal places.' });
    if (body.currency !== 'SGD') errors.push({ field: 'currency', message: 'Currency must be SGD.' });
    if (typeof body.branchId !== 'string' || !/^[A-Za-z0-9_-]{1,40}$/.test(body.branchId))
      errors.push({ field: 'branchId', message: 'Letters, digits, underscores or hyphens, up to 40 characters.' });
    if (errors.length) throw new Problem(400, 'validation-error', 'Validation failed', 'Some fields need attention.', errors);

    let client: Client;
    try {
      client = accessibleClient(actor, String(body.clientId));
    } catch {
      throw new Problem(404, 'resource-unavailable', 'Client unavailable', 'This client record is unavailable.');
    }
    if (client.lifecycle !== 'ACTIVE' || client.verificationStatus !== 'APPROVED')
      throw new Problem(
        409,
        'client-lifecycle-conflict',
        'Client not eligible',
        'Accounts can only be opened for active, verified clients. Reload the client to see its current state.',
      );

    const account: MockAccount = {
      accountId: crypto.randomUUID(),
      clientId: client.clientId,
      accountType: String(body.accountType).trim(),
      accountStatus: String(body.accountStatus).trim(),
      openingDate: String(body.openingDate),
      initialDeposit: Number(body.initialDeposit),
      currency: 'SGD',
      branchId: String(body.branchId),
      createdAt: now(),
      recordVersion: 1,
      deleted: false,
      hasTransactionReferences: false,
    };
    db.accounts.push(account);
    audit(
      'ACCOUNT_MANAGEMENT',
      actor,
      'ACCOUNT_CREATED',
      'SUCCEEDED',
      { clientId: client.clientId, accountId: account.accountId },
      req.headers['X-Correlation-ID'],
    );
    return ok(publicAccount(account), 201);
  });
});

route('DELETE', '/api/v1/accounts/:id', (req, [id]) => {
  const actor = authenticate(req);
  requireAgent(actor);
  return withIdempotency(req, actor, () => {
    const account = db.accounts.find((a) => a.accountId === id);
    const accessible =
      account &&
      (() => {
        try {
          accessibleClient(actor, account.clientId);
          return true;
        } catch {
          return false;
        }
      })();
    if (!account || !accessible)
      throw new Problem(404, 'resource-unavailable', 'Account unavailable', 'This account record is unavailable.');
    if (account.deleted) return noContent();
    if (account.hasTransactionReferences) {
      audit(
        'ACCOUNT_MANAGEMENT',
        actor,
        'ACCOUNT_DELETE_REJECTED',
        'DENIED',
        { clientId: account.clientId, accountId: id, reasonCode: 'DEPENDENT_TRANSACTIONS' },
        req.headers['X-Correlation-ID'],
      );
      throw new Problem(
        409,
        'dependent-transactions',
        'Transaction references exist',
        'This account has transaction references and cannot be deleted.',
      );
    }
    account.deleted = true;
    audit(
      'ACCOUNT_MANAGEMENT',
      actor,
      'ACCOUNT_DELETED',
      'SUCCEEDED',
      { clientId: account.clientId, accountId: id },
      req.headers['X-Correlation-ID'],
    );
    return noContent();
  });
});

// ---------- Meeting Copilot ----------

function findMeeting(id: string): MockMeeting {
  const meeting = db.meetings.find((m) => m.id === id);
  if (!meeting) throw new Problem(404, 'not-found', 'Meeting not found');
  return meeting;
}

function requireOwnMeeting(user: CrmUser, meeting: MockMeeting, readOnly = false) {
  if (readOnly) requireClientReader(user);
  else requireAgent(user);
  const client = db.clients.find((c) => c.clientId === meeting.clientId);
  if (
    !client ||
    client.lifecycle === 'DELETED' ||
    client.legalEntityId !== LEGAL_ENTITY ||
    (user.role === 'AGENT' && (meeting.agentId !== user.id || client.owningAgentId !== user.id))
  )
    throw new Problem(403, 'FORBIDDEN', 'Not permitted', 'You are not authorized for this client.');
}

/** "Everything gathered so far" - empty (not a 404) before the first message is ever sent. */
// An external tool's sources only count while that tool is connected, so disconnecting Gmail on the
// Connectors page takes email out of new answers, and connecting Zoom brings its notes in.
const CONNECTOR_FOR_SOURCE: Record<string, string> = {
  GMAIL_THREAD: 'gmail',
  CALENDAR_EVENT: 'calendar',
  ZOOM_MEETING_NOTE: 'zoom',
  DRIVE_DOCUMENT: 'drive',
};

function availableItems(meeting: MockMeeting): MockContextItem[] {
  return meeting.contextItems.filter((item) => {
    if (item.sourceKind === 'BANK_TRANSACTION_SUMMARY') return false;
    const connector = CONNECTOR_FOR_SOURCE[item.sourceKind];
    return !connector || findConnector(connector).connected;
  });
}

function meetingSnapshotResponse(meeting: MockMeeting) {
  if (!meeting.snapshotBuiltAt) {
    return { id: null, meetingId: meeting.id, builtAt: null, itemCount: 0, budgetUsed: 0, items: [] };
  }
  const items = availableItems(meeting);
  return {
    id: `${meeting.id}-snapshot`,
    meetingId: meeting.id,
    builtAt: meeting.snapshotBuiltAt,
    itemCount: items.length,
    budgetUsed: items.reduce((sum, item) => sum + item.content.length, 0),
    items,
  };
}

/**
 * A tiny fixed reply per quick action (matched by a keyword in the question), falling back to a
 * plain grounded sentence for a free-form question. Real replies come from Claude; this only
 * needs to look like clean, citation-backed prose for the demo - never raw `[SOURCE_KIND ref]`
 * tags, which the real stub adapter keeps (it's a backend test fixture, not a UI demo one).
 */
function mockAssistantReply(meeting: MockMeeting, question: string): string {
  const lower = question.toLowerCase();
  // Look context up by kind, not position: a prep workspace for a client with no seeded notes has fewer items.
  const available = availableItems(meeting);
  const text = (kind: string) => available.find((i) => i.sourceKind === kind)?.content ?? '';
  const note = text('CRM_NOTE');
  const docStatus = text('CRM_DOCUMENT_STATUS');
  const transfer = text('BANK_TRANSACTION_SUMMARY');
  const firstName = db.clients.find((c) => c.clientId === meeting.clientId)?.firstName ?? 'there';
  const agentName = db.users.find((u) => u.id === meeting.agentId)?.firstName ?? '';
  const bullets = (items: string[], fallback: string) => {
    const present = items.filter(Boolean);
    return (present.length ? present : [fallback]).map((item) => `- ${item}`);
  };
  if (lower.includes('meeting brief')) {
    return [
      '## Client Overview',
      `${meeting.title} - existing client, ${meeting.prepOnly ? 'no meeting scheduled yet' : 'one upcoming meeting on file'}.`,
      '',
      '## Recent Developments',
      ...bullets([note], 'No recent notes on file.'),
      '',
      '## Important Transactions',
      ...bullets([transfer], 'Transaction data is unavailable.'),
      '',
      '## Outstanding Actions',
      ...bullets([docStatus], 'Nothing outstanding.'),
      '',
      '## Topics to Discuss',
      ...bullets(meeting.talkingPoints ?? [], 'Review the client’s current goals.'),
      '',
      '## Suggested Questions',
      ...bullets(meeting.suggestedQuestions ?? [], 'Has anything changed since we last spoke?'),
      '',
      '## Previous Interaction Summary',
      text('ZOOM_MEETING_NOTE') || 'No prior meeting notes on file yet.',
    ].join('\n');
  }
  if (lower.includes('recent activity')) {
    const outstanding = docStatus.startsWith('Outstanding') ? `There's also an outstanding item: ${docStatus.toLowerCase()}` : docStatus;
    return [note, outstanding, transfer && `On the transaction side: ${transfer}`].filter(Boolean).join(' ');
  }
  if (lower.includes('follow-up') || lower.includes('follow up')) {
    const followUp = meeting.followUp ?? 'our recent conversation. Please let me know if anything has changed.';
    return `Draft for review\n\nHi ${firstName},\n\nI am following up on ${followUp}\n\n[Add the outcomes and commitments confirmed during the meeting before using this draft.]\n\nBest regards,\n${agentName}`;
  }
  return `Here's what's on file: ${[note, docStatus, transfer].filter(Boolean).join(' ')}`;
}

function toDocumentResponse(d: MockGeneratedDocument) {
  return {
    id: d.id,
    meetingId: d.meetingId,
    packId: d.packId,
    kind: d.kind,
    status: d.status,
    version: d.version,
    body: d.body,
    createdAt: d.createdAt,
    updatedAt: d.updatedAt,
  };
}

function findDocument(req: TransportRequest, id: string): MockGeneratedDocument {
  const document = db.generatedDocuments.find((d) => d.id === id);
  if (!document) throw new Problem(404, 'not-found', 'Document not found');
  requireOwnMeeting(authenticate(req), findMeeting(document.meetingId), req.method === 'GET');
  return document;
}

const REVIEWABLE = ['READY_FOR_REVIEW', 'NEEDS_REVIEW'];

function messageResponse(message: MockMessage) {
  return {
    ...message,
    sources: message.sources.map((item) => ({
      sourceType: item.sourceKind,
      sourceId: item.sourceRef,
      title: item.title,
      timestamp: item.occurredAt,
      sourceUrl: item.sourceUrl,
    })),
  };
}

function copilotEvent(req: TransportRequest, meetingId: string, action: string) {
  db.copilotEvents.push({
    action,
    actorId: authenticate(req).id,
    meetingId,
    occurredAt: now(),
    correlationId: req.headers['X-Correlation-ID'],
  });
}

function connectorResponse(connector: MockConnector) {
  return {
    id: connector.id,
    connected: connector.connected,
    account: connector.connected ? connector.account : null,
    // Shown as "last synced" on a connected source; always a few minutes ago rather than a stale stored time.
    lastSyncedAt: connector.connected ? new Date(Date.now() - 4 * 60_000).toISOString() : null,
  };
}

function findConnector(id: string): MockConnector {
  const connector = db.connectors.find((c) => c.id === id);
  if (!connector) throw new Problem(404, 'not-found', 'Connector not found');
  return connector;
}

route('GET', '/api/v1/connectors', (req) => {
  requireAgent(authenticate(req));
  const items = db.connectors.map(connectorResponse);
  return ok({
    gmailEnabled: findConnector('gmail').connected,
    calendarEnabled: findConnector('calendar').connected,
    items,
  });
});

route('POST', '/api/v1/connectors/:id/connect', (req, [id]) => {
  const user = authenticate(req);
  requireAgent(user);
  const connector = findConnector(id);
  connector.connected = true;
  connector.account = user.email;
  connector.connectedAt = now();
  return ok(connectorResponse(connector));
});

route('POST', '/api/v1/connectors/:id/disconnect', (req, [id]) => {
  requireAgent(authenticate(req));
  const connector = findConnector(id);
  connector.connected = false;
  connector.account = null;
  connector.connectedAt = null;
  return ok(connectorResponse(connector));
});

/** What a meeting response carries; the client name lets a list show who the meeting is for. */
function meetingSummary(m: MockMeeting) {
  const client = db.clients.find((c) => c.clientId === m.clientId);
  return {
    id: m.id,
    title: m.title,
    scheduledStart: m.scheduledStart,
    scheduledEnd: m.scheduledEnd,
    origin: m.origin,
    clientId: m.clientId,
    clientName: client ? `${client.firstName} ${client.lastName}` : undefined,
    prepOnly: m.prepOnly === true,
  };
}

/** Context for a client with no seeded notes: only what the CRM record itself holds. */
function clientContext(client: Client): MockContextItem[] {
  const accounts = db.accounts.filter((a) => a.clientId === client.clientId && !a.deleted);
  const types = [...new Set(accounts.map((a) => a.accountType))].join(', ');
  const item = (ordinal: number, sourceKind: string, sourceRef: string, content: string, title: string): MockContextItem => ({
    id: crypto.randomUUID(),
    sourceKind,
    sourceRef,
    occurredAt: client.updatedAt,
    content,
    ordinal,
    title,
    sourceUrl: null,
  });
  return [
    item(
      0,
      'CRM_PROFILE',
      'profile-1',
      `${client.firstName} ${client.lastName} has been a client since ${client.createdAt.slice(0, 10)}. Verification status: ${client.verificationStatus.toLowerCase()}.`,
      'Client profile',
    ),
    item(
      1,
      'CRM_DOCUMENT_STATUS',
      'doc-1',
      client.verificationStatus === 'APPROVED'
        ? 'All required documents are on file and verified.'
        : 'Outstanding document: identity verification is still pending.',
      'Document status',
    ),
    item(
      2,
      'BANK_TRANSACTION_SUMMARY',
      'acct-1',
      accounts.length ? `Holds ${accounts.length} account${accounts.length === 1 ? '' : 's'}: ${types}.` : 'No accounts opened yet.',
      'Account summary',
    ),
  ];
}

route('GET', '/api/v1/meetings', (req) => {
  const user = authenticate(req);
  requireClientReader(user);
  const items = db.meetings
    .filter(
      (m) =>
        (user.role !== 'AGENT' || m.agentId === user.id) &&
        db.clients.some(
          (c) =>
            c.clientId === m.clientId &&
            (user.role !== 'AGENT' || c.owningAgentId === user.id) &&
            c.legalEntityId === LEGAL_ENTITY &&
            c.lifecycle !== 'DELETED',
        ) &&
        (m.prepOnly === true || new Date(m.scheduledStart).getTime() > Date.now()),
    )
    // Scheduled meetings first by time, then prep workspaces that have no scheduled time.
    .sort((a, b) => Number(a.prepOnly === true) - Number(b.prepOnly === true) || a.scheduledStart.localeCompare(b.scheduledStart))
    .map(meetingSummary);
  return ok({ items });
});

// Starts (or reopens) prep for any of the agent's clients, whether or not a meeting is scheduled.
route('POST', '/api/v1/meetings', (req) => {
  const user = authenticate(req);
  requireAgent(user);
  const { clientId } = (req.body ?? {}) as { clientId?: string };
  const client = db.clients.find((c) => c.clientId === clientId);
  if (!client || client.owningAgentId !== user.id || client.lifecycle === 'DELETED')
    throw new Problem(403, 'FORBIDDEN', 'Not permitted', 'You are not authorized for this client.');
  const existing = db.meetings.find(
    (m) =>
      m.agentId === user.id && m.clientId === client.clientId && (m.prepOnly === true || new Date(m.scheduledStart).getTime() > Date.now()),
  );
  if (existing) return ok(meetingSummary(existing));
  const start = now();
  const meeting: MockMeeting = {
    id: crypto.randomUUID(),
    agentId: user.id,
    clientId: client.clientId,
    title: `Client prep - ${client.firstName} ${client.lastName}`,
    scheduledStart: start,
    scheduledEnd: start,
    origin: 'CRM',
    snapshotBuiltAt: null,
    prepOnly: true,
    contextItems: clientContext(client),
  };
  db.meetings.push(meeting);
  copilotEvent(req, meeting.id, 'PREP_STARTED');
  return ok(meetingSummary(meeting), 201);
});

route('GET', '/api/v1/meetings/:id', (req, [id]) => {
  const user = authenticate(req);
  const meeting = findMeeting(id);
  requireOwnMeeting(user, meeting, req.method === 'GET');
  const readiness = db.generatedDocuments
    .filter((d) => d.meetingId === meeting.id)
    .map((d) => ({ documentId: d.id, kind: d.kind, status: d.status, version: d.version }));
  return ok({ ...meetingSummary(meeting), readiness });
});

route('GET', '/api/v1/meetings/:id/context-snapshots/latest', (req, [id]) => {
  const user = authenticate(req);
  const meeting = findMeeting(id);
  requireOwnMeeting(user, meeting, req.method === 'GET');
  return ok(meetingSnapshotResponse(meeting));
});

/** A meeting the caller is allowed to see; 404 if it does not exist, 403 if it is not theirs. */
function ownMeeting(req: TransportRequest, id: string): MockMeeting {
  const user = authenticate(req);
  const meeting = findMeeting(id);
  requireOwnMeeting(user, meeting, req.method === 'GET');
  return meeting;
}

/** A meeting's chats, most recently active first. Archived chats are not shown. */
function chatsFor(meetingId: string): MockChat[] {
  return db.chats.filter((c) => c.meetingId === meetingId && !c.archived).sort((a, b) => b.updatedAt.localeCompare(a.updatedAt));
}

function findChat(meeting: MockMeeting, chatId: string): MockChat {
  const chat = db.chats.find((c) => c.id === chatId && c.meetingId === meeting.id && !c.archived);
  if (!chat) throw new Problem(404, 'not-found', 'Chat not found');
  return chat;
}

function chatSummary(chat: MockChat) {
  const last = chat.messages[chat.messages.length - 1];
  return {
    id: chat.id,
    title: chat.title,
    createdAt: chat.createdAt,
    updatedAt: chat.updatedAt,
    messageCount: chat.messages.length,
    preview: last
      ? last.content
          .replace(/[#\n]+/g, ' ')
          .trim()
          .slice(0, 80)
      : '',
  };
}

function newChat(meeting: MockMeeting): MockChat {
  const at = now();
  const chat: MockChat = {
    id: crypto.randomUUID(),
    meetingId: meeting.id,
    title: NEW_CHAT_TITLE,
    createdAt: at,
    updatedAt: at,
    archived: false,
    messages: [],
  };
  db.chats.push(chat);
  return chat;
}

function requireContent(req: TransportRequest): string {
  const { content } = (req.body ?? {}) as { content?: string };
  if (!content?.trim()) throw new Problem(400, 'validation-error', 'content is required');
  return content.trim();
}

/** Adds the agent's question and the copilot's reply to `chat`, and returns the reply. */
function appendTurn(req: TransportRequest, meeting: MockMeeting, chat: MockChat, question: string): MockMessage {
  chat.messages.push({ id: crypto.randomUUID(), role: 'AGENT', content: question, createdAt: now(), sources: [] });
  // No manual "build a snapshot" step - the copilot decides for itself what to gather, per
  // question, mirroring the real agentic tool-calling loop. The first turn is when anything
  // is first "gathered" for this meeting's compact sidebar card.
  meeting.snapshotBuiltAt ??= now();
  const reply: MockMessage = {
    id: crypto.randomUUID(),
    role: 'ASSISTANT',
    content: mockAssistantReply(meeting, question),
    createdAt: now(),
    sources: availableItems(meeting),
  };
  chat.messages.push(reply);
  if (chat.title === NEW_CHAT_TITLE) chat.title = chatTitle(question);
  chat.updatedAt = reply.createdAt;
  copilotEvent(req, meeting.id, 'CHAT_MESSAGE_SENT');
  copilotEvent(req, meeting.id, 'CONTEXT_RETRIEVED');
  return reply;
}

route('GET', '/api/v1/meetings/:id/chats', (req, [id]) => ok({ items: chatsFor(ownMeeting(req, id).id).map(chatSummary) }));

route('POST', '/api/v1/meetings/:id/chats', (req, [id]) => {
  const meeting = ownMeeting(req, id);
  // A second blank chat adds nothing: reuse the newest one while it is still empty.
  const newest = chatsFor(meeting.id)[0];
  if (newest && newest.messages.length === 0) return ok(chatSummary(newest));
  return ok(chatSummary(newChat(meeting)), 201);
});

route('PATCH', '/api/v1/meetings/:id/chats/:id', (req, [meetingId, chatId]) => {
  const chat = findChat(ownMeeting(req, meetingId), chatId);
  const { title, archived } = (req.body ?? {}) as { title?: string; archived?: boolean };
  if (title !== undefined) {
    if (!title.trim()) throw new Problem(400, 'validation-error', 'title is required');
    chat.title = title.trim().slice(0, 80);
  }
  if (archived === true) chat.archived = true;
  return ok(chatSummary(chat));
});

route('GET', '/api/v1/meetings/:id/chats/:id/messages', (req, [meetingId, chatId]) =>
  ok({ items: findChat(ownMeeting(req, meetingId), chatId).messages.map(messageResponse) }),
);

route('POST', '/api/v1/meetings/:id/chats/:id/messages', (req, [meetingId, chatId]) => {
  const meeting = ownMeeting(req, meetingId);
  const chat = findChat(meeting, chatId);
  return ok(messageResponse(appendTurn(req, meeting, chat, requireContent(req))));
});

// The real service keeps one conversation per meeting at these paths; here that is the most recently active chat.
route('GET', '/api/v1/meetings/:id/conversation/messages', (req, [id]) => {
  const meeting = ownMeeting(req, id);
  return ok({ items: (chatsFor(meeting.id)[0]?.messages ?? []).map(messageResponse) });
});

route('POST', '/api/v1/meetings/:id/conversation/messages', (req, [id]) => {
  const meeting = ownMeeting(req, id);
  const question = requireContent(req);
  return ok(messageResponse(appendTurn(req, meeting, chatsFor(meeting.id)[0] ?? newChat(meeting), question)));
});

route('POST', '/api/v1/meetings/:id/conversation/messages/:id/save-as-document', (req, [meetingId, messageId]) => {
  const user = authenticate(req);
  const meeting = findMeeting(meetingId);
  requireOwnMeeting(user, meeting, req.method === 'GET');
  const message = db.chats
    .filter((c) => c.meetingId === meeting.id)
    .flatMap((c) => c.messages)
    .find((m) => m.id === messageId && m.role === 'ASSISTANT');
  if (!message) throw new Problem(404, 'not-found', 'Message not found');
  const { kind } = (req.body ?? {}) as { kind?: string };
  if (
    !kind ||
    !['MEETING_BRIEF', 'TALKING_POINTS', 'FOLLOW_UP_EMAIL', 'CLIENT_RECAP', 'ACTION_ITEM_SUMMARY', 'PROPOSAL_OUTLINE'].includes(kind)
  )
    throw new Problem(400, 'validation-error', 'A supported document kind is required');

  const document: MockGeneratedDocument = {
    id: crypto.randomUUID(),
    meetingId: meeting.id,
    packId: crypto.randomUUID(),
    kind,
    status: 'READY_FOR_REVIEW',
    version: 1,
    body: message.content,
    createdAt: now(),
    updatedAt: now(),
    edited: false,
    sources: structuredClone(message.sources),
  };
  db.generatedDocuments.push(document);
  copilotEvent(req, meeting.id, 'DOCUMENT_SAVED');
  return ok(toDocumentResponse(document));
});

route('GET', '/api/v1/documents/:id', (req, [id]) => {
  authenticate(req);
  return ok(toDocumentResponse(findDocument(req, id)));
});

route('PATCH', '/api/v1/documents/:id', (req, [id]) => {
  authenticate(req);
  const document = findDocument(req, id);
  if (!REVIEWABLE.includes(document.status))
    throw new Problem(409, 'conflicting-state', `cannot edit a document in status ${document.status}`);
  const { body } = (req.body ?? {}) as { body?: string };
  if (!body?.trim()) throw new Problem(400, 'validation-error', 'body is required');
  document.body = body;
  document.status = 'READY_FOR_REVIEW';
  document.edited = true;
  document.updatedAt = now();
  copilotEvent(req, document.meetingId, 'DOCUMENT_EDITED');
  return ok(toDocumentResponse(document));
});

route('POST', '/api/v1/documents/:id/regenerate', (req, [id]) => {
  authenticate(req);
  const document = findDocument(req, id);
  if (![...REVIEWABLE, 'GENERATION_FAILED'].includes(document.status))
    throw new Problem(409, 'conflicting-state', `cannot regenerate a document in status ${document.status}`);
  const next: MockGeneratedDocument = {
    ...structuredClone(document),
    id: crypto.randomUUID(),
    version:
      Math.max(...db.generatedDocuments.filter((d) => d.packId === document.packId && d.kind === document.kind).map((d) => d.version)) + 1,
    status: document.edited ? 'NEEDS_REVIEW' : 'READY_FOR_REVIEW',
    edited: false,
    body: mockAssistantReply(
      { ...findMeeting(document.meetingId), contextItems: document.sources },
      document.kind === 'MEETING_BRIEF' ? 'meeting brief' : document.kind === 'FOLLOW_UP_EMAIL' ? 'follow-up' : 'recent activity',
    ),
    createdAt: now(),
    updatedAt: now(),
  };
  db.generatedDocuments.push(next);
  copilotEvent(req, document.meetingId, 'DOCUMENT_REGENERATED');
  return ok(toDocumentResponse(next));
});

route('POST', '/api/v1/documents/:id/approve', (req, [id]) => {
  authenticate(req);
  const document = findDocument(req, id);
  if (!REVIEWABLE.includes(document.status))
    throw new Problem(409, 'conflicting-state', `cannot approve a document in status ${document.status}`);
  document.status = 'APPROVED';
  document.updatedAt = now();
  copilotEvent(req, document.meetingId, 'DOCUMENT_APPROVED');
  return ok(toDocumentResponse(document));
});

route('GET', '/api/v1/documents/:id/sources', (req, [id]) => {
  authenticate(req);
  const document = findDocument(req, id);
  const items = document.sources.map((item) => ({
    id: `${document.id}-${item.id}`,
    documentId: document.id,
    sourceKind: item.sourceKind,
    sourceRef: item.sourceRef,
    occurredAt: item.occurredAt,
    title: item.title,
    sourceUrl: item.sourceUrl,
  }));
  return ok({ items });
});

// Browser demo has no PDF renderer; do not download a placeholder instead of the document.
route('GET', '/api/v1/documents/:id/export.pdf', (req, [id]) => {
  requireAgent(authenticate(req));
  authenticate(req);
  findDocument(req, id);
  throw new Problem(
    501,
    'not-implemented',
    'PDF export unavailable in browser demo',
    'Use the connected meeting service to export the saved document.',
  );
});

// The prototype's stand-in for the service's Drive export. The real service answers 501 until its
// Google Docs connector is enabled; here it succeeds while Google Drive is connected, because the
// real export would need that access, and otherwise tells the agent to connect it.
route('POST', '/api/v1/documents/:id/export/google-docs', (req, [id]) => {
  authenticate(req);
  findDocument(req, id);
  if (!findConnector('drive').connected) {
    throw new Problem(
      409,
      'conflicting-state',
      'Google Drive is not connected',
      'Connect Google Drive in Connectors to save documents as Google Docs.',
    );
  }
  return ok({ url: 'https://docs.google.com/document/u/0/' });
});

// ---------- Lake agent (prototype) ----------
// Canned answers in the shape of the real lake agent, so the page can be reviewed without Bedrock.
// The real service writes and runs its own SQL; these show what a cached answer, a refusal and
// follow-up suggestions look like.

const LAKE_STARTERS = [
  'How many cases are open in each category right now?',
  'Which clients were charged the same amount twice within 10 minutes?',
  'What is the median number of days to close a dispute?',
  'Which agents have the most open cases?',
  'How has the failed-withdrawal rate changed month by month?',
];
const lakeAsked = new Map<string, { question: string; count: number }>();
const lakeAnswers = new Map<string, Record<string, unknown>>();
const lakeKey = (question: string) =>
  question
    .toLowerCase()
    .replace(/[^\w\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();

const lakeJobs = new Map<
  string,
  { answer: Record<string, unknown>; steps: { kind: string; text: string; rows?: number }[]; shown: number }
>();

function lakeSteps(question: string) {
  const q = question.toLowerCase();
  if (/(email|phone|name|nric|address|who is)/.test(q)) return [];
  if (/(twice|duplicate|same amount)/.test(q))
    return [
      { kind: 'query', text: 'Finding the same amount charged twice within 10 minutes', rows: 4 },
      { kind: 'query', text: 'Checking which of those clients have an open dispute', rows: 4 },
    ];
  return [
    { kind: 'query', text: 'Counting open and closed cases per category', rows: 3 },
    { kind: 'query', text: 'Working out the median days to close', rows: 3 },
  ];
}

function lakeReply(question: string) {
  const q = question.toLowerCase();
  if (/(email|phone|name|nric|address|who is)/.test(q)) {
    return {
      answer:
        'The lake does not hold names, emails, phone numbers, NRICs or addresses, so I cannot give them. I can count clients by group instead.',
      queries: [],
      followUps: ['How many clients have an open dispute?', 'How many cases are open in each category right now?'],
    };
  }
  if (/(twice|duplicate|same amount)/.test(q)) {
    return {
      answer:
        '**4 clients** were charged SGD 89.90 twice, one minute apart, on 13 Oct 2026. Only one of them has an open transaction dispute.\n\n| Client | Amount | Open dispute |\n|---|---|---|\n| client_1c27a78ae5506bed | 89.90 | no |\n| client_432a4d78b446a636 | 89.90 | no |\n| client_da596c1ec5949983 | 89.90 | no |\n| client_ee35e2ee58c07c4e | 89.90 | yes |\n\nThree of them may not know yet: worth checking before they complain.',
      queries: [
        {
          sql: "WITH pairs AS (SELECT a.client, a.amount FROM transactions a JOIN transactions b ON a.client = b.client AND a.amount = b.amount AND b.occurred_at > a.occurred_at AND b.occurred_at <= a.occurred_at + INTERVAL 10 MINUTE WHERE a.status = 'COMPLETED' AND b.status = 'COMPLETED')\nSELECT client, amount, EXISTS (SELECT 1 FROM cases c WHERE c.client = pairs.client AND c.category = 'TRANSACTION_DISPUTE' AND c.status NOT IN ('COMPLETED','REJECTED')) AS open_dispute FROM pairs",
          columns: ['client', 'amount', 'open_dispute'],
          rows: [
            ['client_1c27a78ae5506bed', 89.9, false],
            ['client_432a4d78b446a636', 89.9, false],
            ['client_da596c1ec5949983', 89.9, false],
            ['client_ee35e2ee58c07c4e', 89.9, true],
          ],
          error: null,
        },
      ],
      followUps: ['How much money do those duplicate charges add up to?', 'Which agent owns each of these clients?'],
    };
  }
  return {
    answer:
      'Open and closed cases by category:\n\n| Category | Open | Closed | Median days to close |\n|---|---|---|---|\n| GENERAL_ENQUIRY | 3 | 1 | 1.2 |\n| PERSONAL_DETAILS_CHANGE | 1 | 2 | 5.6 |\n| TRANSACTION_DISPUTE | 4 | 8 | 4.2 |\n\nDisputes are the bulk of the work: 12 of 19 cases, closing in about 4 days.',
    queries: [
      {
        sql: "SELECT category, count(*) FILTER (WHERE status NOT IN ('COMPLETED','REJECTED')) AS open, count(*) FILTER (WHERE status IN ('COMPLETED','REJECTED')) AS closed FROM cases GROUP BY 1 ORDER BY 1",
        columns: ['category', 'open', 'closed'],
        rows: [
          ['GENERAL_ENQUIRY', 3, 1],
          ['PERSONAL_DETAILS_CHANGE', 1, 2],
          ['TRANSACTION_DISPUTE', 4, 8],
        ],
        error: null,
      },
    ],
    followUps: ['Which agents have the most open cases?', 'What is the median number of days to close a dispute?'],
  };
}

route('POST', '/api/v1/lake/ask', (req) => {
  requireAdmin(authenticate(req));
  const { question, history } = (req.body ?? {}) as { question?: string; history?: unknown[] };
  if (!question?.trim()) throw new Problem(400, 'validation-error', 'Ask a question.');
  const key = lakeKey(question);
  const seen = lakeAsked.get(key);
  lakeAsked.set(key, { question: question.trim(), count: (seen?.count ?? 0) + 1 });
  const cached = !history?.length ? lakeAnswers.get(key) : undefined;
  if (cached) return ok({ ...cached, cached: true });
  const answer = {
    id: crypto.randomUUID(),
    question: question.trim(),
    flags: [],
    unchecked: [],
    dataAsOf: new Date(Date.now() - 6 * 60_000).toISOString(),
    model: 'prototype',
    cached: false,
    ...lakeReply(question),
  };
  if (!history?.length) lakeAnswers.set(key, answer);
  // Like the real agent, a new answer is worked out in steps the page shows while it waits.
  const steps = lakeSteps(question);
  const jobId = crypto.randomUUID();
  lakeJobs.set(jobId, { answer, steps, shown: 1 });
  return ok({ jobId, status: 'running', steps: steps.slice(0, 1) }, 202);
});

route('GET', '/api/v1/lake/ask/:id', (req, [id]) => {
  requireAdmin(authenticate(req));
  const job = lakeJobs.get(id);
  if (!job) throw new Problem(404, 'not-found', 'That question has expired; ask again.');
  if (job.shown >= job.steps.length) {
    lakeJobs.delete(id);
    return ok({ ...job.answer, steps: job.steps });
  }
  job.shown += 1;
  return ok({ jobId: id, status: 'running', steps: job.steps.slice(0, job.shown) }, 202);
});

route('GET', '/api/v1/lake/suggest', (req, _params, query) => {
  requireAdmin(authenticate(req));
  const typed = lakeKey(query.get('q') ?? '');
  const asked = [...lakeAsked.values()].sort((a, b) => b.count - a.count).map((a) => a.question);
  const all = [...new Set([...asked, ...LAKE_STARTERS])];
  const words = typed.split(' ').filter(Boolean);
  const matching = typed
    ? all.filter((q) => lakeKey(q).startsWith(typed) || words.some((w) => w.length > 2 && lakeKey(q).includes(w)))
    : all;
  return ok({ suggestions: matching.slice(0, 6) });
});

route('GET', '/api/v1/lake/popular', (req) => {
  requireAdmin(authenticate(req));
  const asked = [...lakeAsked.values()].sort((a, b) => b.count - a.count);
  return ok({ questions: asked.slice(0, 8) });
});

route('POST', '/api/v1/lake/feedback', (req) => {
  requireAdmin(authenticate(req));
  const { id, helpful } = (req.body ?? {}) as { id?: string; helpful?: boolean };
  const entry = [...lakeAnswers.entries()].find(([, answer]) => answer.id === id);
  if (!helpful && entry) lakeAnswers.delete(entry[0]);
  return noContent();
});

route('POST', '/api/v1/lake/tests', (req) => {
  requireAdmin(authenticate(req));
  return ok({ saved: true }, 201);
});

export async function mockTransport(req: TransportRequest): Promise<TransportResponse> {
  await new Promise((r) => setTimeout(r, 120 + Math.random() * 220));
  const [pathname, qs] = req.path.split('?');
  const query = new URLSearchParams(qs ?? '');
  for (const [method, pattern, handler] of routes) {
    if (method !== req.method) continue;
    const match = pattern.exec(pathname);
    if (!match) continue;
    try {
      const response = handler(req, match.slice(1), query);
      persist();
      return { ...response, headers: { ...response.headers, 'x-correlation-id': req.headers['X-Correlation-ID'] } };
    } catch (error) {
      persist();
      if (error instanceof Problem) {
        return {
          status: error.status,
          headers: { 'x-correlation-id': req.headers['X-Correlation-ID'] },
          body: {
            type: 'about:blank',
            title: error.title,
            status: error.status,
            detail: error.detail,
            code: error.code,
            correlationId: req.headers['X-Correlation-ID'],
            errors: error.errors,
          },
        };
      }
      return {
        status: 500,
        headers: {},
        body: { title: 'Internal error', status: 500, code: 'internal-error', correlationId: req.headers['X-Correlation-ID'] },
      };
    }
  }
  return { status: 404, headers: {}, body: { title: 'Not found', status: 404, code: 'not-found' } };
}

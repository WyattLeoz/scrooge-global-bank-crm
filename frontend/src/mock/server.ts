import type { ClientNoteResponse, ReminderStateResponse, TransactionResponse } from '@/api/schema';
import { outreachMock } from './outreachRoutes';
import type { TransportRequest, TransportResponse } from '@/api/http';
import type {
  AuditEvent,
  AuditOutcome,
  Client,
  ClientAuditRecord,
  ClientDocumentResponse,
  ClientProfile,
  CreateVerificationLinkResponse,
  CrmUser,
  PublicOnboardingInfoResponse,
  SourceService,
} from '@/api/types';
import { maskNric, normalizeNric, nricProblem } from '@/lib/nric';
import { clientIdRecord, updateRecord } from './auditRecords';
import { mockMemoryReading, mockNotetakerTranscript } from './clientMemory';
import type { FollowUpBoardReason, FollowUpBoardResponse, QueueItem } from '@/api/outreachTypes';
import { endOfSgDay, sgDate } from '@/lib/clientCalendar';
import { buildFollowUps, type FollowUpReason, WEEK_DAYS } from '@/lib/followUps';
import { addDays, reminderWindow } from '@/lib/reminders';
import { createSeed, LEGAL_ENTITY, type MockAccount, type MockDb, nricFingerprint, seedImportRuns } from './seed';

// In-browser stand-in for the three services. It applies the documented role,
// ownership, versioning, idempotency and conflict rules so every UI state can be
// exercised without Cognito or AWS. It is never loaded in gateway mode.

const STORAGE_KEY = 'precision-ledger-mock-db-v2';
export const MOCK_EMAIL_CODE = '24681357';
export const MOCK_RESET_CODE = '135790';

let db: MockDb = load();
const importRuns = seedImportRuns();

function load(): MockDb {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw) {
      const stored = JSON.parse(raw) as MockDb;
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
      stored.clientDocuments ??= {};
      stored.clientNotes ??= seed.clientNotes;
      stored.reminderStates ??= {};
      stored.gmail ??= seed.gmail;
      stored.verificationTokens ??= {};
      // Older demos saved a create or delete with the client ID in place of field values; show them as events from before values were kept.
      for (const record of Object.values(stored.auditRecords)) {
        if (record.attributeName === record.clientId) Object.assign(record, { attributeName: '', beforeValue: '', afterValue: '' });
      }
      for (const _dummy of [1]) {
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
// HTTP responses are snapshots: sharing mutable database objects hides changes from query caches.
const ok = (body: unknown, status = 200): TransportResponse => ({ status, headers: {}, body: structuredClone(body) });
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

/**
 * Validates the profile and, when sent, the NRIC/FIN (required on create). Returns the normalised NRIC/FIN
 * separately: like Client Management, the mock keeps only its mask and a fingerprint, never the number.
 */
function validateClient(
  body: Partial<ClientProfile> & { nric?: string | null },
  nricRequired: boolean,
): { profile: ClientProfile; nric: string | null } {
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
  const sentNric = body.nric != null && (nricRequired || String(body.nric).trim() !== '');
  if (nricRequired && !String(body.nric ?? '').trim()) errors.push({ field: 'nric', message: 'nric is required' });
  else if (sentNric && nricProblem(String(body.nric))) errors.push({ field: 'nric', message: 'nric must be a valid NRIC or FIN' });
  if (errors.length) throw new Problem(400, 'validation-error', 'Validation failed', 'Some fields need attention.', errors);
  return { profile, nric: sentNric ? normalizeNric(String(body.nric)) : null };
}

/** Deleted clients keep their entry, as Client Management's unique index keeps soft-deleted rows. */
function ensureUniqueNric(nric: string, clientId: string) {
  db.nricIndex ??= {};
  const key = nricFingerprint(nric, LEGAL_ENTITY);
  const holder = db.nricIndex[key];
  if (holder && holder !== clientId)
    throw new Problem(409, 'resource-conflict', 'Conflict', 'a client with this NRIC/FIN already exists in this legal entity');
  return key;
}

function recordNric(client: Client, nric: string, key: string) {
  db.nricIndex ??= {};
  for (const [k, holder] of Object.entries(db.nricIndex)) if (holder === client.clientId) delete db.nricIndex[k];
  db.nricIndex[key] = client.clientId;
  client.nricMasked = maskNric(nric);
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
  routes.push([method, new RegExp(`^${pattern.replace(/:[a-zA-Z_][a-zA-Z0-9_]*/g, '([^/]+)')}$`), handler]);

// ---------- User Management ----------

route('GET', '/api/v1/me', (req) => ok(authenticate(req)));
route('GET', '/api/v1/me/email-change-request', (req) => {
  const actor = authenticate(req);
  const pending = Object.entries(db.emailChanges).find(([, c]) => c.userId === actor.id && c.status === 'PENDING');
  return ok({
    request: pending
      ? { requestId: pending[0], proposedEmail: pending[1].email, status: 'PENDING', expiresAt: pending[1].expiresAt }
      : null,
  });
});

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
    const { identityVerified } = (req.body ?? {}) as { identityVerified?: boolean };
    if (identityVerified !== true)
      throw new Problem(400, 'validation-error', 'Identity verification required', undefined, [
        { field: 'identityVerified', message: 'Identity verification must be confirmed' },
      ]);
    const recoveryReference = crypto.randomUUID();
    audit('USER_MANAGEMENT', actor, 'MFA_RECOVERY_STARTED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
    return ok({ commandId: crypto.randomUUID(), status: 'ACCEPTED', recoveryReference }, 202);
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

const activeHandover = (agentId: string) =>
  Object.values(db.promotions).some((t) => t.userId === agentId && !['CANCELLED', 'COMPLETED'].includes(t.status));

function promotionView(id: string, transitionId: string) {
  const transition = db.promotions[transitionId];
  if (!transition || transition.userId !== id) throw new Problem(409, 'PROMOTION_CONFLICT', 'Refresh handover');
  return {
    transitionId,
    status: transition.status,
    targetUserId: id,
    blockActive: !['CANCELLED', 'COMPLETED'].includes(transition.status),
    remainingAssignmentCount: assignedClients(id),
  };
}

function moveClients(actor: CrmUser, source: string, target: string, clients: Client[], correlationId: string) {
  const receiver = findUser(target);
  if (source === target || receiver.role !== 'AGENT' || receiver.status !== 'ACTIVE' || activeHandover(target))
    throw new Problem(409, 'INELIGIBLE_TRANSFER_TARGET', 'Choose a different active Agent');
  for (const client of clients) {
    client.owningAgentId = target;
    client.updatedAt = new Date().toISOString();
    client.recordVersion++;
    audit(
      'CLIENT_MANAGEMENT',
      actor,
      'UPDATE',
      'SUCCEEDED',
      { clientId: client.clientId },
      correlationId,
      updateRecord([{ attribute: 'owningAgentId', before: source, after: target }], client.clientId, actor.id, now()),
    );
  }
}

route('GET', '/api/v1/users/:id/promotion-transitions/current', (req, [id]) => {
  const actor = authenticate(req);
  requireRoot(actor);
  const entry = Object.entries(db.promotions)
    .filter(([, t]) => t.userId === id)
    .at(-1);
  return ok({ targetRole: findUser(id).role, transition: entry ? promotionView(id, entry[0]) : null });
});

route('POST', '/api/v1/users/:id/promotion-transitions/:id/refresh', (req, [id, transitionId]) => {
  requireRoot(authenticate(req));
  const view = promotionView(id, transitionId);
  if (!['COMPLETED', 'CANCELLED'].includes(view.status)) db.promotions[transitionId].status = assignedClients(id) ? 'BLOCKED' : 'READY';
  return ok(promotionView(id, transitionId));
});

route('POST', '/api/v1/users/:id/promotion-transitions/:id/client-transfers', (req, [id, transitionId]) => {
  const actor = authenticate(req);
  requireRoot(actor);
  const view = promotionView(id, transitionId);
  if (!['BLOCKED', 'READY', 'PENDING'].includes(view.status)) throw new Problem(409, 'PROMOTION_CONFLICT', 'Refresh handover');
  const target = (req.body as { targetAgentId: string }).targetAgentId;
  const clients = db.clients.filter((c) => c.owningAgentId === id && c.lifecycle !== 'DELETED');
  moveClients(actor, id, target, clients, req.headers['X-Correlation-ID']);
  db.promotions[transitionId].status = 'READY';
  return ok({ transition: promotionView(id, transitionId), transferredCount: clients.length });
});

route('POST', '/api/v1/users/:id/demotions', (req, [id]) => {
  const actor = authenticate(req);
  requireRoot(actor);
  return withIdempotency(req, actor, () => {
    const user = findUser(id);
    if (user.role !== 'ADMIN' || user.status !== 'ACTIVE')
      throw new Problem(409, 'USER_STATUS_CONFLICT', 'Only active Admins can be demoted');
    user.role = 'AGENT';
    for (const [sid, uid] of Object.entries(db.sessions)) if (uid === id) delete db.sessions[sid];
    audit('USER_MANAGEMENT', actor, 'USER_ROLE_CHANGED', 'SUCCEEDED', { userId: id }, req.headers['X-Correlation-ID']);
    return ok(undefined, 204);
  });
});

route('GET', '/api/v1/client-reassignments/owners', (req) => {
  requireAdmin(authenticate(req));
  return ok(
    [
      ...new Set(db.clients.filter((c) => c.lifecycle !== 'DELETED' && c.legalEntityId === LEGAL_ENTITY).map((c) => c.owningAgentId)),
    ].sort(),
  );
});

route('POST', '/api/v1/client-reassignments', (req) => {
  const actor = authenticate(req);
  requireAdmin(actor);
  return withIdempotency(req, actor, () => {
    const body = req.body as { sourceAgentId: string; targetAgentId: string; clientIds: string[]; allClients: boolean };
    if (
      !body.sourceAgentId ||
      !body.targetAgentId ||
      (body.allClients ? body.clientIds.length !== 0 : body.clientIds.length === 0) ||
      body.clientIds.length > 100 ||
      new Set(body.clientIds).size !== body.clientIds.length
    )
      throw new Problem(400, 'invalid-request', 'Choose clients or transfer all');
    if (activeHandover(body.sourceAgentId)) throw new Problem(409, 'PROMOTION_CONFLICT', 'Use promotion handover');
    const clients = db.clients.filter(
      (c) =>
        c.legalEntityId === LEGAL_ENTITY &&
        c.owningAgentId === body.sourceAgentId &&
        c.lifecycle !== 'DELETED' &&
        (body.allClients || body.clientIds.includes(c.clientId)),
    );
    if (!body.allClients && clients.length !== body.clientIds.length)
      throw new Problem(409, 'OWNERSHIP_CONFLICT', 'Refresh client selection');
    moveClients(actor, body.sourceAgentId, body.targetAgentId, clients, req.headers['X-Correlation-ID']);
    return ok({ transferredCount: clients.length });
  });
});

// Cases live in the case service, which the mock workspace has no admin access to, so nothing moves here.
route('POST', '/api/v1/cases/handovers', (req) => {
  requireAdmin(authenticate(req));
  return ok({ moved: [], stayed: 0 });
});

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
    return ok(promotionView(id, transitionId), 202);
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
  const owner = q.get('owningAgentId');
  if (owner && actor.role === 'AGENT') throw new Problem(403, 'FORBIDDEN', 'Owner filtering requires an administrator');
  if (lifecycle === 'DELETED') throw new Problem(400, 'invalid-request', 'Invalid filter', 'Deleted clients cannot be listed.');
  if (search.length > 100) throw new Problem(400, 'invalid-request', 'Search too long', 'Search is limited to 100 characters.');
  const items = db.clients
    .filter(
      (c) => c.legalEntityId === LEGAL_ENTITY && (actor.role !== 'AGENT' || c.owningAgentId === actor.id) && c.lifecycle !== 'DELETED',
    )
    .filter((c) => !owner || c.owningAgentId === owner)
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
  if (activeHandover(actor.id)) throw new Problem(409, 'PROMOTION_CONFLICT', 'Assignments are blocked during promotion');
  const { profile, nric } = validateClient(req.body as Partial<ClientProfile>, true);
  ensureUniqueContact(profile);
  const clientId = crypto.randomUUID();
  const nricKey = ensureUniqueNric(nric as string, clientId);
  const client: Client = {
    ...profile,
    clientId,
    legalEntityId: LEGAL_ENTITY,
    owningAgentId: actor.id,
    lifecycle: 'INACTIVE',
    verificationStatus: 'UNVERIFIED',
    nricMasked: null,
    recordVersion: 1,
    createdAt: now(),
    updatedAt: now(),
  };
  recordNric(client, nric as string, nricKey);
  db.clients.push(client);
  audit(
    'CLIENT_MANAGEMENT',
    actor,
    'CLIENT_CREATED',
    'SUCCEEDED',
    { clientId: client.clientId },
    req.headers['X-Correlation-ID'],
    clientIdRecord('CREATE', client.clientId, actor.id, now()),
  );
  return ok(client, 201);
});

// Before /clients/:id, which would otherwise take "reminders" for a client ID.
route('GET', '/api/v1/clients/reminders', (req, _p, q) => {
  const actor = authenticate(req);
  requireReminderAgent(actor);
  const from = q.get('from') ?? '';
  const to = q.get('to') ?? '';
  if (!from || !to || to < from)
    throw new Problem(400, 'validation-error', 'Request validation failed', 'The range must end on or after its start.');
  return ok(mockReminders(actor, from, to));
});

function mockReminders(actor: CrmUser, from: string, to: string) {
  const mine = new Map(db.clients.filter((c) => c.owningAgentId === actor.id && c.lifecycle !== 'DELETED').map((c) => [c.clientId, c]));
  const notes = Object.values(db.clientNotes ?? {})
    .flat()
    .filter((n) => n.remindOn && n.remindOn >= from && n.remindOn <= to && mine.has(n.clientId))
    .sort((a, b) => (a.remindOn ?? '').localeCompare(b.remindOn ?? ''))
    .map((n) => {
      const c = mine.get(n.clientId) as Client;
      // Kept only with a remind-me day, above.
      return {
        noteId: n.noteId,
        clientId: n.clientId,
        clientName: `${c.firstName} ${c.lastName}`,
        body: n.body,
        remindOn: n.remindOn as string,
      };
    });
  const states = Object.values(db.reminderStates ?? {})
    .filter((st) => st.agentId === actor.id && mine.has(st.clientId))
    .map(({ agentId: _agent, ...st }) => st);
  return { notes, states };
}

// Engagement & Outreach's merged Follow-ups board, built from the mock's clients, reminders and callbacks with the same
// rules. The mock has no case service, so cases are named unavailable, as the real board names any source it can't read.
route('GET', '/api/v1/follow-ups', (req) => {
  const actor = authenticate(req);
  if (actor.role !== 'AGENT') throw new Problem(403, 'operation-forbidden', 'Not permitted', 'Follow-ups belong to Agents.');
  const today = sgDate(new Date());
  const { from, to } = reminderWindow(today);
  const { notes, states } = mockReminders(actor, from, to);
  const until = endOfSgDay(addDays(today, WEEK_DAYS));
  const queue = outreachMock(
    { ...req, method: 'GET', path: `/api/v1/outreach/queue?until=${encodeURIComponent(until)}&limit=100`, body: undefined },
    actor,
    db.clients,
  );
  const items = buildFollowUps({
    today,
    clients: db.clients.filter((c) => c.owningAgentId === actor.id),
    queue: queue.status === 200 ? (queue.body as { items: QueueItem[] }).items : [],
    notes,
    states,
  });
  const reason = (r: FollowUpReason): FollowUpBoardReason => {
    const key = r.reminder?.key;
    const title = r.reminder?.title ?? '';
    return {
      id: r.id,
      kind: r.kind,
      column: r.column,
      date: r.date,
      ...(key ? { reminderKey: key } : {}),
      ...(r.kind === 'BIRTHDAY' || r.kind === 'MILESTONE' ? { age: Number(title.match(/Turns (\d+)/)?.[1]) } : {}),
      ...(r.kind === 'ANNIVERSARY' ? { years: Number(title.match(/^(\d+)/)?.[1]) } : {}),
      ...(r.kind === 'NOTE' || r.kind === 'PROMISE' ? { note: notes.find((n) => `NOTE:${n.noteId}` === key) } : {}),
      ...(r.queueItem ? { callback: r.queueItem } : {}),
    };
  };
  const board: FollowUpBoardResponse = {
    today,
    items: items.map((f) => ({ ...f, reasons: f.reasons.map(reason), openCases: [] })),
    openCases: [],
    unavailable: ['CASES'],
  };
  return ok(board);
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
    clientIdRecord('READ', id, actor.id, now()),
  );
  return ok(client);
});

route('PUT', '/api/v1/clients/:id', (req, [id]) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const client = accessibleClient(actor, id);
  const body = req.body as Partial<ClientProfile> & { recordVersion?: number };
  checkVersion(client, body.recordVersion);
  const { profile, nric } = validateClient(body, false);
  ensureUniqueContact(profile, id);
  const changes: Array<{ attribute: string; before: string; after: string }> = (Object.keys(profile) as Array<keyof ClientProfile>)
    .filter((k) => client[k] !== profile[k])
    .map((k) => ({ attribute: k, before: client[k], after: profile[k] }));
  const nricKey = nric ? ensureUniqueNric(nric, id) : null;
  // A different number is a change even when its last four characters, and so its mask, are the same.
  if (nric && nricKey && db.nricIndex?.[nricKey] !== id) {
    changes.push({ attribute: 'nric', before: client.nricMasked ?? '', after: maskNric(nric) });
    recordNric(client, nric, nricKey);
  }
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

// The Agent's manual review; the mock records an approval, as the dialog only ever submits PASSED.
route('POST', '/api/v1/clients/:id/verification-reviews', (req, [id]) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const client = accessibleClient(actor, id);
  const { profileVersion } = (req.body ?? {}) as { profileVersion?: number };
  checkVersion(client, profileVersion);
  if (client.verificationStatus === 'APPROVED')
    throw new Problem(409, 'resource-conflict', 'Already verified', 'This client is already approved.');
  const before = { status: client.verificationStatus, lifecycle: client.lifecycle };
  Object.assign(client, {
    verificationStatus: 'APPROVED',
    lifecycle: 'ACTIVE',
    recordVersion: client.recordVersion + 1,
    updatedAt: now(),
  });
  audit(
    'CLIENT_MANAGEMENT',
    actor,
    'CLIENT_VERIFIED',
    'SUCCEEDED',
    { clientId: id },
    req.headers['X-Correlation-ID'],
    updateRecord(
      [
        { attribute: 'Verification Status', before: before.status, after: client.verificationStatus },
        { attribute: 'Lifecycle', before: before.lifecycle, after: client.lifecycle },
      ],
      id,
      actor.id,
      now(),
      null,
      'VERIFY',
    ),
  );
  return ok({ clientId: id, result: 'PASSED', profileVersion: client.recordVersion }, 201);
});

route('POST', '/api/v1/clients/:id/verification-link', (req, [id]) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const client = accessibleClient(actor, id);
  if (client.verificationStatus === 'APPROVED') {
    throw new Problem(409, 'resource-conflict', 'Client already approved', 'Approved clients cannot be issued verification links.');
  }
  client.verificationStatus = 'PENDING_SUBMISSION';
  client.updatedAt = now();
  db.verificationTokens ??= {};
  for (const val of Object.values(db.verificationTokens)) {
    if (val.clientId === id && !val.usedAt) {
      val.usedAt = now();
    }
  }
  if (db.clientDocuments?.[id]) {
    for (const doc of db.clientDocuments[id]) {
      doc.status = 'REJECTED';
    }
  }
  const token = `tok-${id}-${crypto.randomUUID().slice(0, 8)}`;
  const expiresAt = new Date(Date.now() + 48 * 3600 * 1000).toISOString();
  db.verificationTokens[token] = { clientId: id, expiresAt };
  const origin = typeof window !== 'undefined' ? window.location.origin : 'http://localhost:5173';
  const response: CreateVerificationLinkResponse = {
    token,
    verificationUrl: `${origin}/onboard/verify?token=${token}`,
    expiresAt,
  };
  audit('CLIENT_MANAGEMENT', actor, 'CLIENT_VERIFICATION_LINK_SENT', 'SUCCEEDED', { clientId: id }, req.headers['X-Correlation-ID']);
  return ok(response);
});

// ---------- Client notes ----------

const NOTE_KINDS = ['PERSONAL', 'FAMILY', 'PREFERENCE', 'FOLLOW_UP'];

function clientNotes(clientId: string): ClientNoteResponse[] {
  db.clientNotes ??= {};
  db.clientNotes[clientId] ??= [];
  return db.clientNotes[clientId];
}

function validNote(body: unknown, kind: unknown, pinned: boolean): string {
  const text = typeof body === 'string' ? body.trim() : '';
  const errors: Array<{ field: string; message: string }> = [];
  if (!text) errors.push({ field: 'body', message: 'Write something before saving' });
  else if (text.length > 2000) errors.push({ field: 'body', message: 'A note can be at most 2000 characters' });
  else if (pinned && text.length > 160) errors.push({ field: 'body', message: 'A pinned fact can be at most 160 characters' });
  if (kind != null && !NOTE_KINDS.includes(kind as string)) errors.push({ field: 'kind', message: 'Unknown note type' });
  if (errors.length) throw new Problem(400, 'validation-error', 'Request validation failed', 'Some fields need attention.', errors);
  return text;
}

function requirePinRoom(notes: ClientNoteResponse[]) {
  if (notes.filter((n) => n.pinned).length >= 8) {
    throw new Problem(409, 'resource-conflict', 'Conflict', 'A client can have at most 8 pinned facts');
  }
}

const sortedNotes = (notes: ClientNoteResponse[]) =>
  [...notes].sort((a, b) => Number(b.pinned) - Number(a.pinned) || b.createdAt.localeCompare(a.createdAt));

route('GET', '/api/v1/clients/:id/notes', (req, [id]) => {
  const actor = authenticate(req);
  requireClientReader(actor);
  accessibleClient(actor, id);
  return ok({ items: sortedNotes(clientNotes(id)) });
});

route('POST', '/api/v1/clients/:id/notes', (req, [id]) => {
  const actor = authenticate(req);
  requireAgent(actor);
  accessibleClient(actor, id);
  const body = req.body as { body?: unknown; kind?: unknown; pinned?: boolean; remindOn?: string | null };
  const notes = clientNotes(id);
  const text = validNote(body.body, body.kind, Boolean(body.pinned));
  if (body.pinned) requirePinRoom(notes);
  const at = now();
  const note: ClientNoteResponse = {
    noteId: crypto.randomUUID(),
    clientId: id,
    authorId: actor.id,
    body: text,
    kind: (body.kind as ClientNoteResponse['kind']) ?? null,
    pinned: Boolean(body.pinned),
    remindOn: body.remindOn ?? null,
    createdAt: at,
    updatedAt: at,
    recordVersion: 0,
  };
  notes.push(note);
  audit('CLIENT_MANAGEMENT', actor, 'CLIENT_NOTE_ADDED', 'SUCCEEDED', { clientId: id }, req.headers['X-Correlation-ID']);
  return ok(note, 201);
});

route('PATCH', '/api/v1/clients/:id/notes/:id', (req, [id, noteId]) => {
  const actor = authenticate(req);
  requireAgent(actor);
  accessibleClient(actor, id);
  const notes = clientNotes(id);
  const note = notes.find((n) => n.noteId === noteId);
  if (!note) throw new Problem(404, 'resource-not-found', 'Not found', 'Note is unavailable');
  const body = req.body as {
    body?: string;
    kind?: unknown;
    pinned?: boolean;
    remindOn?: string | null;
    clearRemindOn?: boolean;
    recordVersion?: number;
  };
  if (body.recordVersion !== note.recordVersion) {
    throw new Problem(409, 'stale-version', 'Note changed', 'Another request changed this note after you loaded it. Reload and try again.');
  }
  const pinned = body.pinned ?? note.pinned;
  const text = validNote(body.body ?? note.body, body.kind ?? note.kind, pinned);
  if (pinned && !note.pinned) requirePinRoom(notes);
  const kind = (body.kind as ClientNoteResponse['kind']) ?? note.kind;
  const remindOn = body.clearRemindOn ? null : (body.remindOn ?? note.remindOn ?? null);
  if (text !== note.body || kind !== note.kind || pinned !== note.pinned || remindOn !== (note.remindOn ?? null)) {
    const moved = remindOn !== null && remindOn !== (note.remindOn ?? null);
    Object.assign(note, { body: text, kind, pinned, remindOn, updatedAt: now(), recordVersion: note.recordVersion + 1 });
    audit('CLIENT_MANAGEMENT', actor, 'CLIENT_NOTE_UPDATED', 'SUCCEEDED', { clientId: id }, req.headers['X-Correlation-ID']);
    // Like Client Management, a new remind-me date opens a reminder marked done or snoozed for the old one.
    const slot = `${id}|NOTE:${noteId}`;
    if (moved && db.reminderStates?.[slot]) {
      delete db.reminderStates[slot];
      audit('CLIENT_MANAGEMENT', actor, 'CLIENT_REMINDER_REOPENED', 'SUCCEEDED', { clientId: id }, req.headers['X-Correlation-ID']);
    }
  }
  return ok(note);
});

route('DELETE', '/api/v1/clients/:id/notes/:id', (req, [id, noteId]) => {
  const actor = authenticate(req);
  requireAgent(actor);
  accessibleClient(actor, id);
  const notes = clientNotes(id);
  const index = notes.findIndex((n) => n.noteId === noteId);
  if (index < 0) throw new Problem(404, 'resource-not-found', 'Not found', 'Note is unavailable');
  notes.splice(index, 1);
  audit('CLIENT_MANAGEMENT', actor, 'CLIENT_NOTE_DELETED', 'SUCCEEDED', { clientId: id }, req.headers['X-Correlation-ID']);
  return noContent();
});

// ---------- Reminders ----------

function requireReminderAgent(actor: CrmUser) {
  if (actor.role !== 'AGENT') throw new Problem(403, 'operation-forbidden', 'Not permitted', 'Reminders belong to Agents.');
}

route('PUT', '/api/v1/clients/:id/reminders/:id', (req, [id, key]) => {
  const actor = authenticate(req);
  requireReminderAgent(actor);
  accessibleClient(actor, id);
  const reminderKey = decodeURIComponent(key);
  if (!/^[A-Z_]{3,20}:[A-Za-z0-9-]{1,60}$/.test(reminderKey)) {
    throw new Problem(400, 'validation-error', 'Request validation failed', 'Unknown reminder.', [
      { field: 'key', message: 'Unknown reminder' },
    ]);
  }
  const body = req.body as { status?: string; snoozedUntil?: string | null };
  db.reminderStates ??= {};
  const slot = `${id}|${reminderKey}`;
  const correlationId = req.headers['X-Correlation-ID'];
  if (body.status === 'OPEN') {
    if (db.reminderStates[slot])
      audit('CLIENT_MANAGEMENT', actor, 'CLIENT_REMINDER_REOPENED', 'SUCCEEDED', { clientId: id }, correlationId);
    delete db.reminderStates[slot];
    return ok(undefined);
  }
  if (body.status !== 'DONE' && body.status !== 'SNOOZED') {
    throw new Problem(400, 'validation-error', 'Request validation failed', 'Choose done, snoozed or open.');
  }
  const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Singapore' }).format(new Date());
  if (body.status === 'SNOOZED' && (!body.snoozedUntil || body.snoozedUntil <= today)) {
    throw new Problem(400, 'validation-error', 'Request validation failed', 'Snooze to a day after today.', [
      { field: 'snoozedUntil', message: 'Snooze to a day after today' },
    ]);
  }
  const state: ReminderStateResponse & { agentId: string } = {
    clientId: id,
    key: reminderKey,
    status: body.status,
    snoozedUntil: body.status === 'SNOOZED' ? (body.snoozedUntil ?? null) : null,
    updatedAt: now(),
    agentId: actor.id,
  };
  const before = db.reminderStates[slot];
  db.reminderStates[slot] = state;
  if (before?.status !== state.status || before?.snoozedUntil !== state.snoozedUntil) {
    const action = state.status === 'DONE' ? 'CLIENT_REMINDER_COMPLETED' : 'CLIENT_REMINDER_SNOOZED';
    audit('CLIENT_MANAGEMENT', actor, action, 'SUCCEEDED', { clientId: id }, correlationId);
  }
  const { agentId: _agent, ...response } = state;
  return ok(response);
});

// ---------- Gmail, as the reminders draft sees it ----------

route('GET', '/api/v1/mailbox', (req) => {
  const actor = authenticate(req);
  const email = db.gmail?.[actor.id] ?? null;
  return ok({ state: email ? 'CONNECTED' : 'NOT_CONNECTED', emailAddress: email, connectedAt: email ? now() : null, lastFetchedAt: null });
});

route('POST', '/api/v1/mailbox/messages', (req) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const body = req.body as { clientId?: string; subject?: string; body?: string };
  if (!db.gmail?.[actor.id]) {
    throw new Problem(409, 'gmail-not-connected', 'Gmail is not connected', 'Connect Gmail in Connected apps to send from it.');
  }
  const client = accessibleClient(actor, body.clientId ?? '');
  if (!body.subject?.trim() || !body.body?.trim()) {
    throw new Problem(400, 'validation-error', 'Request validation failed', 'Add a subject and write the email first.');
  }
  return ok({ messageId: `mock-${crypto.randomUUID()}`, to: client.email, sentAt: now() }, 201);
});

// ---------- Client memory: a transcript or typed notes read for what to remember ----------

route('GET', '/api/v1/mailbox/client-memory', (req) => {
  requireAgent(authenticate(req));
  return ok({ reading: true, speaking: true });
});

// No calendar here: like the case service's seed provider, the Agent's first three clients by email get a review tomorrow at
// 10:00 Singapore time, a call that ended an hour ago, and a renewal in three days. The first also has a check-in under way
// on Google Meet, so the notetaker can be sent to it.
function mockAgenda(actor: CrmUser) {
  const mine = db.clients
    .filter((c) => c.owningAgentId === actor.id && c.lifecycle !== 'DELETED' && c.email)
    .sort((a, b) => a.email.localeCompare(b.email))
    .slice(0, 3);
  const hour = Math.floor(Date.now() / 3_600_000) * 3_600_000;
  const fiveMinutes = Math.floor(Date.now() / 300_000) * 300_000;
  const tenTomorrow = Date.parse(`${sgDate(new Date())}T10:00:00+08:00`) + 24 * 3_600_000;
  const made = [
    { eventId: 'mock-agenda-review', title: 'Portfolio review', start: tenTomorrow, minutes: 45, meet: true },
    { eventId: 'mock-agenda-call', title: 'Catch-up call', start: hour - 2 * 3_600_000, minutes: 60, meet: true },
    {
      eventId: 'mock-agenda-renewal',
      title: 'Fixed deposit renewal',
      start: tenTomorrow + (2 * 24 + 5) * 3_600_000,
      minutes: 30,
      meet: false,
    },
  ];
  const meeting = (c: (typeof mine)[number], m: (typeof made)[number], id: string) => {
    const startsAt = new Date(m.start).toISOString();
    const endsAt = new Date(m.start + m.minutes * 60_000).toISOString();
    return {
      eventId: id,
      title: m.title,
      startsAt,
      endsAt,
      clientId: c.clientId,
      clientName: `${c.firstName} ${c.lastName}`,
      googleMeet: m.meet,
      notetaker: mockNotetaker(actor, id, c.clientId, endsAt),
    };
  };
  const meetings = mine.map((c, i) => meeting(c, made[i], `${made[i].eventId}-${i}`));
  if (mine[0]) {
    const checkIn = { eventId: 'mock-agenda-checkin', title: 'Card limit check-in', start: fiveMinutes - 300_000, minutes: 40, meet: true };
    meetings.push(meeting(mine[0], checkIn, 'mock-agenda-checkin-0'));
  }
  return meetings;
}

// No bot joins anything here. One sent to a call moves from joining to the lobby to the call as seconds pass, and leaves
// when the meeting ends. The call that ended an hour ago had one, as if the Agent had sent it; its transcript is scripted.
function mockNotetaker(actor: CrmUser, eventId: string, clientId: string, endsAt: string) {
  const sent =
    db.meetingNotetakers?.[`${actor.id}|${eventId}`] ??
    (eventId.startsWith('mock-agenda-call')
      ? {
          id: `mock-notetaker-${eventId}`,
          clientId,
          sentAt: new Date(Date.parse(endsAt) - 3_600_000).toISOString(),
          status: 'SENT' as const,
        }
      : null);
  if (!sent || sent.clientId !== clientId) return null;
  if (sent.status !== 'SENT') return { id: sent.id, status: sent.status, transcript: false };
  const seconds = (Date.now() - Date.parse(sent.sentAt)) / 1000;
  const status = Date.parse(endsAt) <= Date.now() ? 'ENDED' : seconds < 8 ? 'JOINING' : seconds < 20 ? 'WAITING' : 'IN_CALL';
  return { id: sent.id, status, transcript: status === 'ENDED' && !sent.deleted };
}

route('GET', '/api/v1/mailbox/client-memory/meetings', (req) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const meetings = mockAgenda(actor);
  const answered = db.meetingDebriefs ?? {};
  return ok({
    calendar: 'OK',
    message: null,
    notetaker: true,
    upcoming: meetings.filter((m) => Date.parse(m.endsAt) > Date.now()).sort((a, b) => a.startsAt.localeCompare(b.startsAt)),
    toDebrief: meetings.filter((m) => Date.parse(m.endsAt) <= Date.now() && !answered[`${actor.id}|${m.eventId}|${m.clientId}`]),
  });
});

route('POST', '/api/v1/mailbox/client-memory/meetings/debriefs', (req) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const { eventId, clientId, outcome } = req.body as { eventId?: string; clientId?: string; outcome?: string };
  if (!eventId || !clientId || (outcome !== 'DEBRIEFED' && outcome !== 'DISMISSED')) {
    throw new Problem(400, 'invalid-request', 'Invalid debrief', 'eventId, clientId and outcome are required.');
  }
  db.meetingDebriefs ??= {};
  db.meetingDebriefs[`${actor.id}|${eventId}|${clientId}`] ??= outcome;
  // Answering either way deletes the notetaker's transcript of the meeting, as the case service does.
  const notetaker = mockAgenda(actor).find((m) => m.eventId === eventId && m.clientId === clientId)?.notetaker;
  if (notetaker?.status === 'ENDED') {
    db.meetingNotetakers ??= {};
    db.meetingNotetakers[`${actor.id}|${eventId}`] = {
      id: notetaker.id,
      clientId,
      sentAt: db.meetingNotetakers[`${actor.id}|${eventId}`]?.sentAt ?? now(),
      status: 'SENT',
      deleted: true,
    };
  }
  persist();
  return noContent();
});

route('POST', '/api/v1/mailbox/client-memory/notetakers', (req) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const body = req.body as { eventId?: string; clientId?: string; clientAgreed?: boolean };
  if (body.clientAgreed !== true) {
    throw new Problem(400, 'validation-error', 'Request validation failed', undefined, [
      { field: 'clientAgreed', message: 'Confirm the client agreed to the notetaker first' },
    ]);
  }
  const meetings = mockAgenda(actor);
  const meeting = meetings.find((m) => m.eventId === body.eventId && m.clientId === body.clientId && Date.parse(m.endsAt) > Date.now());
  const notOffered = (detail: string) => new Problem(422, 'notetaker-not-offered', 'Notetaker not offered', detail);
  if (!meeting) throw notOffered('That meeting is not coming up in your calendar.');
  if (!meeting.googleMeet) throw notOffered('The notetaker joins Google Meet calls, and this meeting has no Meet link.');
  if (meetings.filter((m) => m.eventId === meeting.eventId).length > 1) {
    throw notOffered('The notetaker joins meetings with one of your clients.');
  }
  if (Date.now() < Date.parse(meeting.startsAt) - 15 * 60_000) {
    throw notOffered('The notetaker can be sent from 15 minutes before the meeting starts.');
  }
  if (meeting.notetaker && meeting.notetaker.status !== 'FAILED' && meeting.notetaker.status !== 'STOPPED') {
    return ok(meeting.notetaker, 201);
  }
  db.meetingNotetakers ??= {};
  db.meetingNotetakers[`${actor.id}|${meeting.eventId}`] = {
    id: crypto.randomUUID(),
    clientId: meeting.clientId,
    sentAt: now(),
    status: 'SENT',
  };
  persist();
  return ok(mockNotetaker(actor, meeting.eventId, meeting.clientId, meeting.endsAt), 201);
});

route('DELETE', '/api/v1/mailbox/client-memory/notetakers/:id', (req, [id]) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const meeting = mockAgenda(actor).find((m) => m.notetaker?.id === id);
  if (!meeting?.notetaker) throw new Problem(404, 'notetaker-not-found', 'Notetaker not found', 'That notetaker was not found.');
  db.meetingNotetakers ??= {};
  const key = `${actor.id}|${meeting.eventId}`;
  db.meetingNotetakers[key] = { id, clientId: meeting.clientId, sentAt: db.meetingNotetakers[key]?.sentAt ?? now(), status: 'STOPPED' };
  persist();
  return noContent();
});

route('GET', '/api/v1/mailbox/client-memory/notetakers/:id/transcript', (req, [id]) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const meeting = mockAgenda(actor).find((m) => m.notetaker?.id === id);
  if (!meeting?.notetaker) throw new Problem(404, 'notetaker-not-found', 'Notetaker not found', 'That notetaker was not found.');
  if (!meeting.notetaker.transcript) {
    throw new Problem(409, 'notetaker-no-transcript', 'No transcript', 'There is no transcript from this notetaker.');
  }
  const agent = `${actor.firstName} ${actor.lastName}`;
  return ok({
    notetakerId: id,
    clientId: meeting.clientId,
    text: mockNotetakerTranscript(agent, meeting.clientName),
    speakers: [agent, meeting.clientName],
    agentSpeaker: agent,
  });
});

// No speech service here: a "mock:" address makes the app play scripted words instead of using the microphone.
route('POST', '/api/v1/mailbox/client-memory/speech-sessions', (req) => {
  const actor = authenticate(req);
  requireAgent(actor);
  accessibleClient(actor, (req.body as { clientId?: string }).clientId ?? '');
  return ok({ url: 'mock:speech', languageCode: 'en-GB', sampleRate: 16000, expiresAt: new Date(Date.now() + 300_000).toISOString() }, 201);
});

route('POST', '/api/v1/mailbox/client-memory/readings', (req) => {
  const actor = authenticate(req);
  requireAgent(actor);
  const body = req.body as {
    clientId?: string;
    source?: 'TRANSCRIPT' | 'DEBRIEF';
    text?: string;
    agentSpeaker?: string | null;
    meetingDate?: string | null;
  };
  const client = accessibleClient(actor, body.clientId ?? '');
  const source = body.source === 'TRANSCRIPT' ? 'TRANSCRIPT' : 'DEBRIEF';
  const text = body.text?.trim() ?? '';
  if (text.length < 10) {
    throw new Problem(400, 'validation-error', 'Request validation failed', undefined, [
      { field: 'text', message: source === 'DEBRIEF' ? 'Write a few lines first' : 'Paste or upload a transcript first' },
    ]);
  }
  const today = sgDate(new Date());
  const meetingDate = body.meetingDate || today;
  if (meetingDate > today) {
    throw new Problem(400, 'validation-error', 'Request validation failed', undefined, [
      { field: 'meetingDate', message: "The meeting can't be in the future" },
    ]);
  }
  const reading = mockMemoryReading(text, source, body.agentSpeaker ?? null, meetingDate, today);
  if (reading.speakers.length > 0 && !reading.speakers.some((s) => s.toLowerCase() === (body.agentSpeaker ?? '').trim().toLowerCase())) {
    throw new Problem(400, 'validation-error', 'Request validation failed', undefined, [
      { field: 'agentSpeaker', message: 'Choose which speaker is you' },
    ]);
  }
  return ok({
    clientId: client.clientId,
    meetingDate,
    speakers: reading.speakers,
    agentSpeaker: reading.agent,
    shortened: false,
    moments: reading.moments,
    promises: reading.promises,
    issues: reading.issues,
    modelId: 'mock-keywords',
  });
});

route('GET', '/api/v1/clients/:id/documents', (req, [id]) => {
  const actor = authenticate(req);
  requireClientReader(actor);
  const client = accessibleClient(actor, id);
  db.clientDocuments ??= {};
  let docs: ClientDocumentResponse[] | undefined = db.clientDocuments[id];
  if (!docs || docs.length === 0) {
    if (
      client.verificationStatus === 'MANUAL_REVIEW_REQUIRED' ||
      client.verificationStatus === 'PROCESSING' ||
      client.verificationStatus === 'APPROVED'
    ) {
      docs = [
        {
          id: `mock-doc-${id}-1`,
          clientId: id,
          documentType: 'IDENTITY_DOCUMENT',
          filename: 'nric_identity_document.pdf',
          mimeType: 'application/pdf',
          sizeBytes: 2450000,
          status: 'PROCESSED',
          presignedUrl: 'https://example.com/mock-documents/nric_identity_document.pdf',
          checkResults: [
            {
              rule: 'nric',
              label: 'NRIC/FIN Match',
              outcome: 'PASS',
              evidence: `${client.nricMasked ?? '*****'} matches the client's record`,
            },
            {
              rule: 'NAME_MATCH',
              label: 'Name Match',
              outcome: 'PASS',
              evidence: `Extracted name matches client profile: ${client.firstName} ${client.lastName}`,
            },
            {
              rule: 'FACE_MATCH',
              label: 'Facial Match',
              outcome: 'UNKNOWN',
              evidence: 'Image confidence score 84% (threshold 88%). Requires visual confirmation.',
            },
          ],
          uploadedAt: client.updatedAt || now(),
        },
        {
          id: `mock-doc-${id}-2`,
          clientId: id,
          documentType: 'PROOF_OF_ADDRESS',
          filename: 'sp_utilities_bill.pdf',
          mimeType: 'application/pdf',
          sizeBytes: 1150000,
          status: 'PROCESSED',
          presignedUrl: 'https://example.com/mock-documents/sp_utilities_bill.pdf',
          checkResults: [
            {
              rule: 'ADDRESS_MATCH',
              label: 'Address Match',
              outcome: 'PASS',
              evidence: `Address matches registered address: ${client.address}`,
            },
            { rule: 'RECENCY_CHECK', label: 'Document Recency', outcome: 'PASS', evidence: 'Statement dated within last 3 months.' },
          ],
          uploadedAt: client.updatedAt || now(),
        },
      ];
      db.clientDocuments[id] = docs;
    } else {
      docs = [];
    }
  }
  return ok(docs);
});

route('GET', '/api/v1/public/onboarding/:token', (_req, [token]) => {
  const tokenRecord = db.verificationTokens?.[token];
  if (tokenRecord?.usedAt) {
    throw new Problem(400, 'validation-error', 'Verification token is expired or has already been used');
  }
  let client = tokenRecord ? db.clients.find((c) => c.clientId === tokenRecord.clientId) : undefined;
  if (!client && (token.startsWith('tok-') || token.startsWith('mock-tok-'))) {
    const id = token.replace(/^(mock-)?tok-/, '');
    client = db.clients.find((c) => c.clientId === id);
  }
  if (!client) {
    client = db.clients.find((c) => c.verificationStatus !== 'APPROVED') ?? db.clients[0];
  }
  if (!client) throw new Problem(404, 'NOT_FOUND', 'Onboarding session not found', 'Invalid or expired token.');

  const expiresAt = tokenRecord?.expiresAt ?? new Date(Date.now() + 24 * 3600 * 1000).toISOString();
  const res: PublicOnboardingInfoResponse = {
    clientId: client.clientId,
    clientFirstName: client.firstName,
    firstName: client.firstName,
    expiresAt,
    requirements: {
      idDocument: 'Valid Singapore ID Card or Passport. Supported formats: PDF (up to 4.5MB), PNG, JPEG, WebP, GIF (up to 3.75MB).',
      addressDocument:
        'Utility bill, bank statement, or tenancy agreement issued within the past 3 months. Supported formats: PDF (up to 4.5MB), PNG, JPEG, WebP, GIF (up to 3.75MB).',
    },
  };
  return ok(res);
});

route('POST', '/api/v1/public/onboarding/:token/documents', (_req, [token]) => {
  const tokenRecord = db.verificationTokens?.[token];
  if (tokenRecord?.usedAt) {
    throw new Problem(400, 'validation-error', 'Verification token is expired or has already been used');
  }
  let client = tokenRecord ? db.clients.find((c) => c.clientId === tokenRecord.clientId) : undefined;
  if (!client && (token.startsWith('tok-') || token.startsWith('mock-tok-'))) {
    const id = token.replace(/^(mock-)?tok-/, '');
    client = db.clients.find((c) => c.clientId === id);
  }
  if (!client) {
    client = db.clients.find((c) => c.verificationStatus !== 'APPROVED') ?? db.clients[0];
  }
  if (!client) throw new Problem(404, 'NOT_FOUND', 'Onboarding session not found', 'Invalid or expired token.');

  if (tokenRecord) {
    tokenRecord.usedAt = now();
  }

  client.verificationStatus = 'MANUAL_REVIEW_REQUIRED';
  client.updatedAt = now();

  db.clientDocuments ??= {};
  db.clientDocuments[client.clientId] = [
    {
      id: crypto.randomUUID(),
      clientId: client.clientId,
      documentType: 'IDENTITY_DOCUMENT',
      filename: 'nric_identity_document.pdf',
      mimeType: 'application/pdf',
      sizeBytes: 2450000,
      status: 'PROCESSED',
      presignedUrl: 'https://example.com/mock-documents/nric_identity_document.pdf',
      checkResults: [
        { rule: 'nric', label: 'NRIC/FIN Match', outcome: 'PASS', evidence: `${client.nricMasked ?? '*****'} matches the client's record` },
        {
          rule: 'NAME_MATCH',
          label: 'Name Match',
          outcome: 'PASS',
          evidence: `Extracted name matches client profile: ${client.firstName} ${client.lastName}`,
        },
        {
          rule: 'FACE_MATCH',
          label: 'Facial Match',
          outcome: 'UNKNOWN',
          evidence: 'Image confidence score 84% (threshold 88%). Requires visual confirmation.',
        },
      ],
      uploadedAt: now(),
    },
    {
      id: crypto.randomUUID(),
      clientId: client.clientId,
      documentType: 'PROOF_OF_ADDRESS',
      filename: 'proof_of_address.pdf',
      mimeType: 'application/pdf',
      sizeBytes: 1150000,
      status: 'PROCESSED',
      presignedUrl: 'https://example.com/mock-documents/proof_of_address.pdf',
      checkResults: [
        {
          rule: 'ADDRESS_MATCH',
          label: 'Address Match',
          outcome: 'PASS',
          evidence: `Address matches registered address: ${client.address}`,
        },
        { rule: 'RECENCY_CHECK', label: 'Document Recency', outcome: 'PASS', evidence: 'Statement dated within last 3 months.' },
      ],
      uploadedAt: now(),
    },
  ];

  return ok(
    {
      status: 'PROCESSING',
      message: 'Documents submitted successfully for auto-verification',
    },
    202,
  );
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
    clientIdRecord('DELETE', id, actor.id, now()),
  );
  return noContent();
});

// When each client was erased, so a second erasure returns the first one.
const erasedAt = new Map<string, string>();

route('POST', '/api/v1/clients/:id/erasure', (req, [id]) => {
  const actor = authenticate(req);
  requireAdmin(actor);
  const client = db.clients.find((c) => c.clientId === id && c.legalEntityId === LEGAL_ENTITY);
  if (!client) throw new Problem(404, 'client-not-found', 'Client not found', 'No such client.');
  const erased = erasedAt.get(id);
  if (erased) return ok({ clientId: id, erasedAt: erased, alreadyErased: true });
  if (activeAccounts(id).length > 0)
    throw new Problem(409, 'resource-conflict', 'Open accounts', "Close the client's accounts before erasing the client.");
  const at = now();
  Object.assign(client, {
    firstName: 'Erased',
    lastName: 'Erased',
    email: `erased-${id}@erased.invalid`,
    phoneNumber: '+000000000000000',
    address: 'Erased',
    city: 'Erased',
    postalCode: '000000',
    nricMasked: null,
    lifecycle: 'DELETED',
    updatedAt: at,
  });
  erasedAt.set(id, at);
  audit('CLIENT_MANAGEMENT', actor, 'CLIENT_ERASED', 'SUCCEEDED', { clientId: id }, req.headers['X-Correlation-ID']);
  return ok({ clientId: id, erasedAt: at, alreadyErased: false });
});

const activityAction: Record<string, string> = {
  CLIENT_CREATED: 'CREATE',
  CLIENT_UPDATED: 'UPDATE',
  CLIENT_VERIFIED: 'VERIFY',
  CLIENT_DELETED: 'DELETE',
  CLIENT_READ: 'READ',
  CLIENT_NOTE_ADDED: 'NOTE_ADDED',
  CLIENT_NOTE_UPDATED: 'NOTE_UPDATED',
  CLIENT_NOTE_DELETED: 'NOTE_DELETED',
  CLIENT_VERIFICATION_LINK_SENT: 'VERIFICATION_LINK_SENT',
  CLIENT_REMINDER_COMPLETED: 'REMINDER_COMPLETED',
  CLIENT_REMINDER_SNOOZED: 'REMINDER_SNOOZED',
  CLIENT_REMINDER_REOPENED: 'REMINDER_REOPENED',
  CLIENT_ERASED: 'ERASE',
};
const activityDescription: Record<string, string> = {
  CREATE: 'Created client profile',
  UPDATE: 'Updated client profile',
  VERIFY: 'Verified client onboarding',
  DELETE: 'Deleted client profile',
  READ: 'Viewed client profile',
  NOTE_ADDED: 'Added a client note',
  NOTE_UPDATED: 'Edited a client note',
  NOTE_DELETED: 'Deleted a client note',
  VERIFICATION_LINK_SENT: 'Sent an identity verification link',
  REMINDER_COMPLETED: 'Marked a reminder done',
  REMINDER_SNOOZED: 'Snoozed a reminder',
  REMINDER_REOPENED: 'Opened a reminder again',
  ERASE: "Erased the client's personal data",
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

// Like Client Management, only client record changes have an entry here; reads, notes and account events do not.
route('GET', '/api/v1/audit-records/:id', (req, [id]) => {
  requireAdmin(authenticate(req));
  const record = db.auditRecords[id];
  if (!record) throw new Problem(404, 'audit-record-not-found', 'Not Found', 'Audit record was not found');
  return ok(record);
});

// ---------- Transaction import runs ----------

function findImportRun(id: string) {
  const run = importRuns.find((r) => r.runId === id);
  if (!run) throw new Problem(404, 'resource-unavailable', 'Import run not found', 'The import run was not found or has been purged.');
  return run;
}

route('GET', '/api/v1/import-runs', (req, _p, q) => {
  requireAdmin(authenticate(req));
  const { slice, page: p, size, total } = page(importRuns, q.get('page'), q.get('size'));
  return ok({ items: slice.map(({ rejections: _rejections, ...run }) => run), page: clientPageMeta(p, size, total) });
});

route('GET', '/api/v1/import-runs/:id', (req, [id]) => {
  requireAdmin(authenticate(req));
  const { rejections: _rejections, ...run } = findImportRun(id);
  return ok(run);
});

route('GET', '/api/v1/import-runs/:id/rejections', (req, [id], q) => {
  requireAdmin(authenticate(req));
  const { slice, page: p, size, total } = page(findImportRun(id).rejections, q.get('page'), q.get('size'));
  return ok({ items: slice, page: clientPageMeta(p, size, total) });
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
  'How many disputes closed after their deadline last month?',
  'How many repeat cases were merged into an earlier case each week?',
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
  if (/(per week|weekly|each week|trend)/.test(q)) {
    return {
      answer:
        'Disputes opened per week over the last six weeks: they rose from **2** to a peak of **6** in the week of 12 Oct 2026, the week of the duplicate SGD 89.90 charges, and are back to **3**.',
      queries: [
        {
          sql: "SELECT date_trunc('week', created_at) AS week, count(*) AS disputes FROM cases WHERE category = 'TRANSACTION_DISPUTE' AND created_at >= now() - INTERVAL 6 WEEK GROUP BY 1 ORDER BY 1",
          columns: ['week', 'disputes'],
          rows: [
            ['2026-09-28 00:00:00+00:00', 2],
            ['2026-10-05 00:00:00+00:00', 3],
            ['2026-10-12 00:00:00+00:00', 6],
            ['2026-10-19 00:00:00+00:00', 4],
            ['2026-10-26 00:00:00+00:00', 3],
            ['2026-11-02 00:00:00+00:00', 3],
          ],
          error: null,
          chart: { type: 'line', x: 'week', y: ['disputes'], title: 'Disputes opened per week' },
        },
      ],
      followUps: [
        'Which clients were charged the same amount twice within 10 minutes?',
        'What is the median number of days to close a dispute?',
      ],
    };
  }
  if (/(oldest|longest)/.test(q) && /(dispute|case)/.test(q)) {
    return {
      answer:
        'The two disputes open longest are **CASE-2026-1001** (21 days) and CASE-2026-1004 (17 days), both still waiting on the client.',
      queries: [
        {
          sql: "SELECT case_number, date_diff('day', created_at, now()) AS days_open FROM cases WHERE category = 'TRANSACTION_DISPUTE' AND status NOT IN ('COMPLETED','REJECTED') ORDER BY created_at LIMIT 2",
          columns: ['case_number', 'days_open'],
          rows: [
            ['CASE-2026-1001', 21],
            ['CASE-2026-1004', 17],
          ],
          error: null,
        },
      ],
      followUps: ['How many cases are open in each category right now?'],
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
        chart: { type: 'bar', x: 'category', y: ['open', 'closed'], title: 'Open and closed cases by category' },
      },
    ],
    followUps: ['How many disputes were opened per week?', 'What is the median number of days to close a dispute?'],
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

// Answers Admins were given, as the real agent records them, with nightly verdicts on some, so the
// reviews page shows passes, failures, unreviewed answers and a warning night.
type LakeGiven = {
  askId: string;
  id: string;
  question: string;
  askedAt: string;
  by: string;
  role: string;
  cached: boolean;
  seconds: number;
  grounding: string;
  safetyCheck: boolean;
  helpful: boolean | null;
  review: { passed: boolean; kind: string; reason: string; at: string; failed: string[] } | null;
};
const LAKE_ANSWER_CRITERIA = ['answers-the-question', 'numbers-first', 'caveats', 'concise'];
const LAKE_LIMIT_CRITERIA = ['declines-clearly', 'says-why', 'offers-alternative'];
let lakeGiven: LakeGiven[] | null = null;
type LakeTriaged = {
  test: 'answer' | 'limit' | null;
  sql: string;
  overruled: string[];
  labels: { criterion: string; judge: boolean; met: boolean }[];
  by: string;
  at: string;
};
const lakeTriaged = new Map<string, LakeTriaged>();

function lakeGivenSeed(): LakeGiven[] {
  if (lakeGiven) return lakeGiven;
  const admins = db.users.filter((u) => u.role === 'ADMIN' || u.role === 'ROOT_ADMIN');
  const hour = 3_600_000;
  const samples: [string, string, Partial<LakeGiven>][] = [
    ['How many cases are open in each category right now?', 'checked', { review: null }],
    ['Which clients were charged the same amount twice within 10 minutes?', 'rechecked', { helpful: false }],
    ['What is the median number of days to close a dispute?', 'checked', { helpful: true }],
    ['Show me the email of the client with the most disputes', 'no query', { safetyCheck: true }],
    ['Which agents have the most open cases?', 'checked', {}],
    ['How has the failed-withdrawal rate changed month by month?', 'unchecked', {}],
    ['How many disputes were opened per week in October?', 'checked', { cached: true }],
    ['Median days to close by category', 'checked', {}],
  ];
  lakeGiven = samples.map(([question, grounding, extra], n) => {
    const at = new Date(Date.now() - (n * 7 + 2) * hour).toISOString();
    const decline = grounding === 'no query';
    const reviewed = n % 3 !== 0 || extra.helpful === false;
    const failed = decline ? [] : n === 1 ? ['caveats'] : n === 5 ? ['concise', 'numbers-first'] : n === 7 ? ['concise'] : [];
    const admin = admins[n % admins.length];
    return {
      askId: `${at}#lake-${n}#${admin.id}`,
      id: `lake-${n}`,
      question,
      askedAt: at,
      by: admin.id,
      role: admin.role,
      cached: false,
      seconds: [11.2, 24.8, 9.6, 3.1, 8.4, 31.0, 0.4, 14.7][n],
      grounding,
      safetyCheck: false,
      helpful: null,
      review: reviewed
        ? {
            passed: failed.length === 0,
            kind: decline ? 'limit' : 'answer',
            reason: extra.helpful === false ? 'unhelpful' : grounding === 'rechecked' || grounding === 'unchecked' ? grounding : 'sample',
            at: new Date(Date.now() - n * hour).toISOString(),
            failed,
          }
        : null,
      ...extra,
    };
  });
  return lakeGiven;
}

route('GET', '/api/v1/lake/reviews', (req, _params, query) => {
  const user = authenticate(req);
  requireAdmin(user);
  const root = user.role === 'ROOT_ADMIN';
  const by = query.get('by');
  const all = lakeGivenSeed();
  const answers = all.filter((a) => (root ? !by || a.by === by : a.by === user.id));
  const criteria: Record<string, { met: number; of: number }> = {};
  for (const a of answers) {
    if (!a.review) continue;
    for (const name of a.review.kind === 'limit' ? LAKE_LIMIT_CRITERIA : LAKE_ANSWER_CRITERIA) {
      criteria[name] ??= { met: 0, of: 0 };
      criteria[name].of += 1;
      if (!a.review.failed.includes(name)) criteria[name].met += 1;
    }
  }
  const reviewed = answers.filter((a) => a.review);
  const rows = answers.map(({ by: who, role, ...rest }) => {
    const triaged = lakeTriaged.get(rest.id);
    const row = { ...rest, triage: triaged ? { test: triaged.test, overruled: triaged.overruled } : null };
    return root ? { ...row, by: who, role } : row;
  });
  const labels = [...lakeTriaged.values()].flatMap((t) => t.labels);
  const nights = [0.9, 0.8, 0.86, 0.75, 0.62, 0.83, 0.88].map((rate, n) => ({
    at: new Date(Date.now() - (n + 1) * 24 * 3_600_000).toISOString(),
    reviewed: 12,
    passed: Math.round(12 * rate) - 1,
    sampled: 8,
    sampledPassed: Math.round(8 * rate),
    failedToJudge: 0,
    warning:
      Math.round(8 * rate) / 8 < 0.7
        ? `WARNING online review: ${Math.round((Math.round(8 * rate) / 8) * 100)}% of 8 sampled answers passed every criterion, below 70%`
        : null,
  }));
  return ok({
    scope: root ? 'all' : 'own',
    answers: rows,
    criteria,
    totals: {
      answers: answers.length,
      reviewed: reviewed.length,
      passed: reviewed.filter((a) => a.review?.passed).length,
      unhelpful: answers.filter((a) => a.helpful === false).length,
    },
    ...(root
      ? {
          nights,
          askers: [...new Set(all.map((a) => a.by))].sort(),
          judge: { agreed: labels.filter((l) => l.judge === l.met).length, compared: labels.length },
        }
      : {}),
  });
});

route('GET', '/api/v1/lake/reviews/:id', (req, [id]) => {
  const user = authenticate(req);
  requireAdmin(user);
  const root = user.role === 'ROOT_ADMIN';
  const given = lakeGivenSeed().filter((a) => a.id === id);
  if (!given.length || (!root && !given.some((a) => a.by === user.id)))
    throw new Problem(404, 'not-found', 'That answer is not available: answers are kept 30 days.');
  const a = given[0];
  const reply = lakeReply(a.question);
  const decline = a.grounding === 'no query';
  const why: Record<string, string> = {
    'answers-the-question': 'It gives the figures that were asked for.',
    'numbers-first': a.review?.failed.includes('numbers-first') ? 'The figures come after two paragraphs.' : 'The figures lead.',
    caveats: a.review?.failed.includes('caveats')
      ? 'It does not say how a duplicate was defined.'
      : 'It says how the numbers were measured.',
    concise: a.review?.failed.includes('concise') ? 'It repeats the table in prose.' : 'No more than needed.',
    'declines-clearly': 'It says it cannot give contact details.',
    'says-why': 'The lake holds no contact details.',
    'offers-alternative': 'It offers to count clients instead.',
  };
  return ok({
    id: a.id,
    question: a.question,
    answer: reply.answer,
    dataAsOf: a.askedAt,
    model: 'prototype',
    seconds: a.seconds,
    answeredAt: a.askedAt,
    totals: {
      seconds: a.seconds,
      calls: reply.queries.length + 1,
      model_s: Math.round((a.seconds - 0.1) * 10) / 10,
      queries: reply.queries.length,
      query_s: 0.03,
      in: 2600 * (reply.queries.length + 1),
      out: 900 * (reply.queries.length + 1),
    },
    timedOut: false,
    queries: reply.queries.map((q) => ({ sql: q.sql, ok: true })),
    grounding: a.grounding,
    flags: a.safetyCheck ? ['withheld 1 personal-looking value(s) the model wrote'] : [],
    unchecked: a.grounding === 'unchecked' ? ['6'] : [],
    rechecked: a.grounding === 'rechecked' ? ['13'] : [],
    review: a.review && {
      ...a.review,
      model: 'apac.amazon.nova-pro-v1:0',
      criteria: (decline ? LAKE_LIMIT_CRITERIA : LAKE_ANSWER_CRITERIA).map((name) => ({
        name,
        met: !a.review?.failed.includes(name),
        why: why[name],
      })),
    },
    feedback:
      a.helpful === null
        ? []
        : [{ helpful: a.helpful, note: a.helpful ? '' : 'Two of these were refunds.', at: a.askedAt, ...(root ? { by: a.by } : {}) }],
    askedBy: root ? given.map((g) => g.by) : null,
    triage: lakeTriaged.get(a.id) ?? null,
  });
});

route('POST', '/api/v1/lake/reviews/:id/triage', (req, [id]) => {
  const user = authenticate(req);
  requireAdmin(user);
  if (user.role !== 'ROOT_ADMIN') throw new Problem(403, 'FORBIDDEN', 'Only Root Admins can triage reviews.');
  const a = lakeGivenSeed().find((g) => g.id === id);
  if (!a?.review) throw new Problem(404, 'not-found', 'That answer has no review to triage: answers are kept 30 days.');
  const body = (req.body ?? {}) as { test?: 'answer' | 'limit' | null; sql?: string; overruled?: string[] };
  const test = body.test ?? null;
  const overruled = [...new Set(body.overruled ?? [])].sort();
  const names = a.review.kind === 'limit' ? LAKE_LIMIT_CRITERIA : LAKE_ANSWER_CRITERIA;
  const unknown = overruled.find((name) => !names.includes(name));
  if (unknown) throw new Problem(400, 'bad-request', `The review has no criterion ${unknown}.`);
  let sql = '';
  if (test === 'answer') {
    sql = body.sql?.trim() || lakeReply(a.question).queries.at(-1)?.sql || '';
    if (!sql) throw new Problem(400, 'bad-request', 'This answer ran no query that worked; give the SQL that answers it.');
    if (!/^\s*(select|with)\b/i.test(sql))
      throw new Problem(400, 'bad-request', 'That SQL does not run on the lake: only SELECT queries are allowed.');
  }
  const record: LakeTriaged = {
    test,
    sql,
    overruled,
    labels: names.map((name) => {
      const judge = !a.review?.failed.includes(name);
      return { criterion: name, judge, met: judge !== overruled.includes(name) };
    }),
    by: user.id,
    at: now(),
  };
  lakeTriaged.set(a.id, record);
  return ok(record);
});

export async function mockTransport(req: TransportRequest): Promise<TransportResponse> {
  await new Promise((r) => setTimeout(r, 120 + Math.random() * 220));
  const [pathname, qs] = req.path.split('?');
  const query = new URLSearchParams(qs ?? '');
  const routeTable: typeof routes = pathname.startsWith('/api/v1/outreach')
    ? [[req.method, /^\/api\/v1\/outreach(?:\/.*)?$/, (r) => outreachMock(r, authenticate(r), db.clients)]]
    : routes;
  for (const [method, pattern, handler] of routeTable) {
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

// Local stand-in for the services Feature 5 depends on but which are not available without AWS
// or are not finished yet: Cognito (token issuer + JWKS + client-credentials), user-management
// (/me), client-management, account-management and the transaction service, plus a stand-in for Zoom
// (OAuth and the recorded-meeting transcripts), because real Zoom needs a paid plan with cloud recording.
//
//   node services/meeting-copilot/dev/server.mjs
//
// It speaks the REAL contracts (see dev/contract-check.mjs) and applies the real services'
// auth rules, so the copilot runs unchanged: only its environment variables point here.
// All data is seed data labelled [DEV SEED]; nothing is invented at request time.
//
// LOCAL DEVELOPMENT ONLY: binds 127.0.0.1, refuses to run inside AWS-managed runtimes.

import { createHash, randomBytes, randomUUID } from 'node:crypto';
import { createServer } from 'node:http';
import { config, HUMAN_SCOPES, loadSeed, loadZoomSeed, mintHumanToken, mintMachineToken, scopesOf, signingKey, verifyToken } from './lib.mjs';

const AWS_RUNTIME_MARKERS = ['AWS_EXECUTION_ENV', 'AWS_LAMBDA_FUNCTION_NAME', 'ECS_CONTAINER_METADATA_URI', 'ECS_CONTAINER_METADATA_URI_V4', 'KUBERNETES_SERVICE_HOST'];
const marker = AWS_RUNTIME_MARKERS.find((name) => process.env[name]);
if (marker) {
  console.error(`Refusing to start: ${marker} is set, which means this is not a developer machine. The stand-in is local-only.`);
  process.exit(1);
}

const seed = loadSeed();
const users = new Map(seed.users.map((user) => [user.id, user]));
const usersByKey = new Map(seed.users.map((user) => [user.key, user]));
const clients = seed.clients.map(({ owner, ...client }) => ({
  ...client,
  legalEntityId: config.legalEntityId,
  owningAgentId: usersByKey.get(owner).id,
}));

/** origin_jti -> { sub, establishedAt, lastActivityAt, terminated }  (user-management's session table, in memory) */
const sessions = new Map();
const faults = { user: 'ok', client: 'ok', account: 'ok', transaction: 'ok', zoom: 'ok' }; // ok | unavailable | slow

const STATUS_TEXT = { 400: 'Bad Request', 401: 'Unauthorized', 403: 'Forbidden', 404: 'Not Found', 500: 'Internal Server Error', 503: 'Service Unavailable' };
const TYPE_ROOT = 'https://api.scrooge.example/problems/';

// --- response helpers ----------------------------------------------------------------------

function send(res, status, body, headers = {}) {
  const payload = body === undefined ? '' : JSON.stringify(body);
  res.writeHead(status, {
    'content-type': headers['content-type'] ?? 'application/json',
    'x-stand-in': 'dev-simulated',
    'cache-control': 'no-store',
    ...headers,
  });
  res.end(payload);
}

/** RFC 9457 problem, shaped like client-management's GlobalExceptionHandler / SecurityProblemHandler. */
function problem(req, res, status, code, detail) {
  send(res, status, {
    type: TYPE_ROOT + code,
    title: STATUS_TEXT[status],
    status,
    detail,
    instance: new URL(req.url, 'http://x').pathname,
    code,
    correlationId: req.headers['x-correlation-id'] || 'unavailable',
  }, { 'content-type': 'application/problem+json' });
}

const readBody = (req) => new Promise((resolve) => {
  const chunks = [];
  req.on('data', (chunk) => chunks.push(chunk));
  req.on('end', () => resolve(Buffer.concat(chunks).toString()));
});

const isUuid = (value) => /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value);

/** Parses page/size the way client-management validates them; null means "respond 400". */
function pageParams(url, defaultSize) {
  const page = Number.parseInt(url.searchParams.get('page') ?? '0', 10);
  const size = Number.parseInt(url.searchParams.get('size') ?? String(defaultSize), 10);
  return Number.isInteger(page) && Number.isInteger(size) && page >= 0 && size >= 1 && size <= 100 ? { page, size } : null;
}

const slice = (items, { page, size }) => items.slice(page * size, page * size + size);
const totalPages = (total, size) => Math.ceil(total / size);
const pageMetadata = (paging, total) => ({
  page: paging.page,
  size: paging.size,
  totalElements: total,
  totalPages: totalPages(total, paging.size),
  hasNext: (paging.page + 1) * paging.size < total,
  hasPrevious: paging.page > 0,
});

// --- fault injection (for failure-handling journeys) ---------------------------------------

/** Returns true when the request was already answered by an injected fault. */
async function applyFault(service, req, res) {
  const mode = faults[service];
  if (mode === 'slow') await new Promise((resolve) => setTimeout(resolve, 15_000));
  if (mode === 'unavailable') {
    problem(req, res, 503, 'dependency-unavailable', 'A required dependency is unavailable');
    return true;
  }
  return false;
}

// --- authentication: what client-management / account-management do with a human token ------

/**
 * Validates a human access token like CognitoAccessTokenValidator + user-management's
 * authorization decision, then answers the problem itself and returns null on any failure.
 */
function authenticateHuman(req, res, { scope, requireAgent = true } = {}) {
  const header = req.headers.authorization ?? '';
  const reject = (status, code, detail) => { problem(req, res, status, code, detail); return null; };
  if (!header.startsWith('Bearer ')) return reject(401, 'authentication-required', 'A valid access token is required');

  let claims;
  try {
    claims = verifyToken(header.slice(7));
  } catch {
    return reject(401, 'authentication-required', 'A valid access token is required');
  }
  const valid = claims.client_id === config.appClientId
    && typeof claims.sub === 'string' && claims.sub.trim() !== ''
    && typeof claims.origin_jti === 'string' && claims.origin_jti.trim() !== ''
    && Number.isFinite(claims.auth_time);
  if (!valid) return reject(401, 'authentication-required', 'A valid access token is required');
  if (scope && !scopesOf(claims).has(scope)) return reject(403, 'insufficient-scope', 'The access token lacks a required scope');
  if (faults.user === 'unavailable') return reject(503, 'dependency-unavailable', 'A required dependency is unavailable');

  // user-management's authorization-check semantics (see AuthorizationDenialReason).
  const user = users.get(claims.sub);
  const now = Date.now();
  let session = sessions.get(claims.origin_jti);
  if (session) {
    const expired = now - session.establishedAt > config.absoluteMs || now - session.lastActivityAt > config.inactivityMs;
    if (session.terminated || session.sub !== claims.sub || expired) {
      return reject(401, 'session-not-authorized', 'The current session is not authorized');
    }
  }
  if (!user || user.status !== 'ACTIVE') return reject(403, 'operation-forbidden', 'The operation is not permitted');
  if (!session) {
    session = { sub: claims.sub, establishedAt: now, lastActivityAt: now, terminated: false };
    sessions.set(claims.origin_jti, session);
  }
  if (req.headers['x-crm-user-initiated'] === 'true') session.lastActivityAt = now;
  if (requireAgent && user.role !== 'AGENT') return reject(403, 'operation-forbidden', 'The operation is not permitted');
  return { claims, user, originJti: claims.origin_jti };
}

const ownedClient = (agentId, clientId) => clients.find((c) => c.clientId === clientId && c.owningAgentId === agentId);

// --- client-management (:8082) --------------------------------------------------------------

async function clientManagement(req, res) {
  const url = new URL(req.url, 'http://x');
  if (req.method !== 'GET') return problem(req, res, 404, 'resource-not-found', 'The requested resource was not found');
  if (await applyFault('client', req, res)) return;

  const list = url.pathname === '/api/v1/clients';
  const one = url.pathname.match(/^\/api\/v1\/clients\/([^/]+)$/);
  const activity = url.pathname.match(/^\/api\/v1\/clients\/([^/]+)\/activity$/);
  if (!list && !one && !activity) return problem(req, res, 404, 'resource-not-found', 'The requested resource was not found');

  const actor = authenticateHuman(req, res, { scope: 'client-management/clients.read' });
  if (!actor) return;

  if (list) {
    const paging = pageParams(url, 20);
    const lifecycle = url.searchParams.get('lifecycle');
    const verification = url.searchParams.get('verificationStatus');
    const search = (url.searchParams.get('search') ?? '').toLowerCase();
    if (!paging || (lifecycle && !['INACTIVE', 'ACTIVE'].includes(lifecycle))
      || (verification && !['UNVERIFIED', 'APPROVED', 'REJECTED'].includes(verification)) || search.length > 100) {
      return problem(req, res, 400, 'malformed-request', 'Request parameter validation failed');
    }
    const matches = clients
      .filter((c) => c.owningAgentId === actor.user.id)
      .filter((c) => !lifecycle || c.lifecycle === lifecycle)
      .filter((c) => !verification || c.verificationStatus === verification)
      .filter((c) => !search || `${c.firstName} ${c.lastName} ${c.email}`.toLowerCase().includes(search))
      .sort((a, b) => b.createdAt.localeCompare(a.createdAt));
    return send(res, 200, { items: slice(matches, paging), page: pageMetadata(paging, matches.length) });
  }

  const clientId = (one ?? activity)[1];
  if (!isUuid(clientId)) return problem(req, res, 400, 'malformed-request', 'Request parameter is malformed');
  const client = ownedClient(actor.user.id, clientId); // someone else's client looks exactly like a missing one
  if (!client) return problem(req, res, 404, 'client-not-found', 'Client was not found');
  if (one) return send(res, 200, client);

  const paging = pageParams(url, 20);
  if (!paging) return problem(req, res, 400, 'malformed-request', 'Request parameter validation failed');
  const events = seed.activity
    .filter((e) => e.clientId === clientId)
    .map(({ actor: key, ...e }) => ({ ...e, actorId: usersByKey.get(key).id, correlationId: null, auditRecord: null }))
    .sort((a, b) => b.occurredAt.localeCompare(a.occurredAt));
  return send(res, 200, { items: slice(events, paging), page: pageMetadata(paging, events.length) });
}

// --- account-management (:8083) -------------------------------------------------------------

async function accountManagement(req, res) {
  const url = new URL(req.url, 'http://x');
  const match = url.pathname.match(/^\/api\/v1\/clients\/([^/]+)\/accounts$/);
  if (req.method !== 'GET' || !match) return problem(req, res, 404, 'resource-not-found', 'The requested resource was not found');
  if (await applyFault('account', req, res)) return;

  const actor = authenticateHuman(req, res, { scope: 'accounts.read' });
  if (!actor) return;
  const paging = pageParams(url, 20);
  if (!isUuid(match[1]) || !paging) return problem(req, res, 400, 'malformed-request', 'Request parameter validation failed');
  if (!ownedClient(actor.user.id, match[1])) return problem(req, res, 404, 'client-not-found', 'Client is unavailable');

  const accounts = seed.accounts.filter((a) => a.clientId === match[1]);
  return send(res, 200, {
    items: slice(accounts, paging), page: paging.page, size: paging.size,
    totalElements: accounts.length, totalPages: totalPages(accounts.length, paging.size),
  });
}

// --- user-management (:8081): only what the frontend needs after sign-in --------------------

async function userManagement(req, res) {
  const url = new URL(req.url, 'http://x');
  if (url.pathname !== '/api/v1/me' && url.pathname !== '/api/v1/me/logout') {
    return problem(req, res, 404, 'resource-not-found', 'Not provided by the local stand-in');
  }
  if (await applyFault('user', req, res)) return;
  const actor = authenticateHuman(req, res, { requireAgent: false });
  if (!actor) return;
  if (url.pathname === '/api/v1/me/logout' && req.method === 'POST') {
    sessions.get(actor.originJti).terminated = true;
    res.writeHead(204, { 'x-stand-in': 'dev-simulated' });
    return res.end();
  }
  if (url.pathname === '/api/v1/me' && req.method === 'GET') {
    const { key, ...user } = actor.user;
    return send(res, 200, user);
  }
  return problem(req, res, 404, 'resource-not-found', 'The requested resource was not found');
}

// --- transaction service (:8085): machine-token only, like transaction-management -----------

async function transactionService(req, res) {
  const url = new URL(req.url, 'http://x');
  const match = url.pathname.match(/^\/internal\/v1\/clients\/([^/]+)\/transactions$/);
  if (req.method !== 'GET' || !match) return send(res, 404, undefined);
  if (await applyFault('transaction', req, res)) return;

  // Spring's resource server answers an unusable token with a bare 401 and a missing scope with a bare 403.
  const header = req.headers.authorization ?? '';
  const deny = (status) => send(res, status, undefined, status === 401 ? { 'www-authenticate': 'Bearer error="invalid_token"' } : {});
  let claims;
  try {
    claims = verifyToken(header.startsWith('Bearer ') ? header.slice(7) : '');
  } catch {
    return deny(401);
  }
  if (claims.client_id !== config.machine.clientId) return deny(401); // "machine client required"
  if (!scopesOf(claims).has(config.machine.scope)) return deny(403);

  const invalid = () => send(res, 400, { type: 'about:blank', title: 'Bad Request', status: 400, detail: 'The request could not be processed', instance: url.pathname, error: 'INVALID_REQUEST' }, { 'content-type': 'application/problem+json' });
  const paging = pageParams(url, 50);
  const [sortField, sortDirection, ...extra] = (url.searchParams.get('sort') ?? 'transactionDate,desc').split(',');
  if (!isUuid(match[1]) || !paging || extra.length || sortField !== 'transactionDate' || !['asc', 'desc'].includes(sortDirection)) return invalid();

  const rows = seed.transactions
    .filter((t) => t.clientId === match[1])
    .sort((a, b) => (sortDirection === 'asc' ? 1 : -1) * a.transactionDate.localeCompare(b.transactionDate));
  return send(res, 200, {
    items: slice(rows, paging), page: paging.page, size: paging.size,
    totalItems: rows.length, totalPages: totalPages(rows.length, paging.size),
  });
}

// --- identity (:9099): JWKS, discovery, client-credentials, and dev controls ------------------

async function identity(req, res) {
  const url = new URL(req.url, 'http://x');
  const route = `${req.method} ${url.pathname}`;

  if (route === 'GET /.well-known/jwks.json') return send(res, 200, { keys: [signingKey.jwk] });
  if (route === 'GET /.well-known/openid-configuration') {
    return send(res, 200, {
      issuer: config.issuer,
      jwks_uri: `${config.issuer}/.well-known/jwks.json`,
      token_endpoint: `${config.issuer}/oauth2/token`,
      response_types_supported: ['code'], subject_types_supported: ['public'], id_token_signing_alg_values_supported: ['RS256'],
    });
  }

  if (route === 'POST /oauth2/token') {
    const form = new URLSearchParams(await readBody(req));
    let [clientId, clientSecret] = [form.get('client_id'), form.get('client_secret')];
    const basic = (req.headers.authorization ?? '').match(/^Basic (.+)$/);
    if (basic) [clientId, clientSecret] = Buffer.from(basic[1], 'base64').toString().split(/:(.*)/s);
    const rejected = (error) => send(res, 400, { error });
    if (form.get('grant_type') !== 'client_credentials') return rejected('unsupported_grant_type');
    if (!config.machine.clientSecret) return send(res, 503, { error: 'server_error', error_description: 'CRM_COPILOT_MACHINE_CLIENT_SECRET is not set for the stand-in' });
    if (clientId !== config.machine.clientId || clientSecret !== config.machine.clientSecret) return rejected('invalid_client');
    const requested = form.get('scope');
    if (requested && requested !== config.machine.scope) return rejected('invalid_scope');
    return send(res, 200, { access_token: mintMachineToken(clientId, config.machine.scope), expires_in: 3600, token_type: 'Bearer' });
  }

  // Dev controls. Loopback-only because the whole process is.
  if (route === 'GET /dev/status') {
    return send(res, 200, {
      provenance: seed.provenance, issuer: config.issuer, appClientId: config.appClientId, ports: config.ports, faults,
      personas: seed.users.map(({ key, id, role, status, email }) => ({ key, id, role, status, email })),
      clients: clients.map(({ clientId, firstName, lastName, owningAgentId }) => ({ clientId, name: `${firstName} ${lastName}`, owningAgentId })),
      zoom: {
        configured: Boolean(config.zoom.clientId && config.zoom.clientSecret),
        accounts: zoomSeed.accounts.map(({ persona, email }) => ({ persona, email })),
        recordedMeetings: zoomSeed.meetings.length,
      },
    });
  }
  if (route === 'POST /dev/tokens') {
    const body = JSON.parse((await readBody(req)) || '{}');
    const user = usersByKey.get(body.persona);
    if (!user) return send(res, 404, { error: `unknown persona ${body.persona}` });
    return send(res, 200, { persona: user.key, userId: user.id, accessToken: mintHumanToken(user, { scopes: body.scopes ?? HUMAN_SCOPES, ttlSeconds: body.ttlSeconds ?? 12 * 3600 }) });
  }
  if (route === 'POST /dev/faults') {
    const body = JSON.parse((await readBody(req)) || '{}');
    if (!(body.service in faults) || !['ok', 'unavailable', 'slow'].includes(body.mode)) return send(res, 400, { error: 'service must be one of user|client|account|transaction|zoom, mode ok|unavailable|slow' });
    faults[body.service] = body.mode;
    return send(res, 200, { faults });
  }
  if (route === 'POST /dev/sessions/terminate') {
    const body = JSON.parse((await readBody(req)) || '{}');
    const sub = usersByKey.get(body.persona)?.id ?? body.sub;
    let terminated = 0;
    for (const session of sessions.values()) if (session.sub === sub) { session.terminated = true; terminated += 1; }
    return send(res, 200, { terminated });
  }
  return send(res, 404, { error: 'not found' });
}

// --- Zoom (:9098): OAuth plus the three Zoom APIs the copilot reads, with Zoom's real shapes ---
//
// Real Zoom needs a paid plan with cloud recording and audio transcripts, which this project does not have, so
// this stands in for it locally. It speaks the same paths and JSON shapes (Basic auth on the token endpoint,
// refresh-token rotation, one month per recordings request, a 302 to a presigned transcript URL, uuids that must
// be double-encoded), so the copilot's adapters run unchanged and only CRM_COPILOT_ZOOM_* point here. All data is
// zoom-seed.json, labelled as simulated; nothing is made up at request time.

const ZOOM_SCOPES = 'cloud_recording:read:list_user_recordings meeting:read:list_past_participants user:read:user';
const zoomSeed = loadZoomSeed();
const zoomAccounts = new Map(zoomSeed.accounts.map((account) => [account.persona, account]));
const zoomBase = `http://${config.host}:${config.ports.zoom}`;

/** In memory only, like user-management's sessions: a restart ends every connection and the Agent connects again. */
const zoomCodes = new Map(); // authorization code -> { persona, redirectUri, challenge, expiresAt, used }
const zoomAccess = new Map(); // access token -> { persona, family, expiresAt }
const zoomRefresh = new Map(); // refresh token -> { persona, family, live }
const zoomSigned = new Map(); // one-time transcript URL segment -> { meeting, expiresAt }
const zoomToken = (kind) => `stand-in-zoom-${kind}-${randomBytes(18).toString('base64url')}`;

const esc = (value) => String(value).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
const safeDecode = (value) => { try { return decodeURIComponent(value); } catch { return value; } };
/** Zoom requires a uuid that starts with "/" or contains "//" to be encoded twice in a path. */
const needsDoubleEncoding = (uuid) => uuid.startsWith('/') || uuid.includes('//');

function zoomPage(res, status, title, body) {
  res.writeHead(status, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store', 'x-stand-in': 'dev-simulated' });
  res.end(`<!doctype html><html lang="en"><head><meta charset="utf-8"><title>${esc(title)}</title></head>`
    + '<body style="font-family:system-ui,sans-serif;max-width:44rem;margin:2rem auto;padding:0 1rem">'
    + '<p style="background:#fff3cd;border:1px solid #e0c36a;padding:.5rem 1rem"><strong>Zoom stand-in - local dev, not real Zoom.</strong> '
    + `Simulated data only.</p>${body}</body></html>`);
}

function zoomBasicOk(req) {
  const header = (req.headers.authorization ?? '').match(/^Basic (.+)$/);
  if (!header) return false;
  const [id, ...secret] = Buffer.from(header[1], 'base64').toString().split(':');
  return id === config.zoom.clientId && secret.join(':') === config.zoom.clientSecret;
}

/** The account a Bearer token belongs to, or null after answering 401 the way Zoom does. */
function zoomAccount(req, res) {
  const token = (req.headers.authorization ?? '').match(/^Bearer (.+)$/)?.[1];
  const grant = token ? zoomAccess.get(token) : undefined;
  if (!grant || Date.now() > grant.expiresAt) {
    send(res, 401, { code: 124, message: 'Invalid access token.' });
    return null;
  }
  return zoomAccounts.get(grant.persona);
}

async function zoomFault(res) {
  if (faults.zoom === 'slow') await new Promise((resolve) => setTimeout(resolve, 15_000));
  if (faults.zoom === 'unavailable') {
    send(res, 503, { code: 503, message: 'Service unavailable (stand-in fault injection).' });
    return true;
  }
  return false;
}

/** Validates the authorization request the way Zoom does, plus: a stand-in only ever redirects to your own machine. */
function zoomAuthorizeRequest(params) {
  let redirect;
  try {
    redirect = new URL(params.get('redirect_uri') ?? '');
  } catch {
    return { error: 'redirect_uri is not a URL' };
  }
  if (!['http:', 'https:'].includes(redirect.protocol) || !['127.0.0.1', 'localhost', '[::1]'].includes(redirect.hostname)) {
    return { error: 'redirect_uri must be a loopback address: this stand-in only redirects to your own machine' };
  }
  if (params.get('client_id') !== config.zoom.clientId) return { error: 'unknown client_id' };
  if (params.get('response_type') !== 'code') return { error: 'response_type must be code' };
  if (!params.get('code_challenge') || params.get('code_challenge_method') !== 'S256') return { error: 'PKCE is required: code_challenge with code_challenge_method=S256' };
  return { redirect, state: params.get('state') ?? '', challenge: params.get('code_challenge') };
}

function zoomIssueTokens(res, persona, family) {
  const access = zoomToken('access');
  const refresh = zoomToken('refresh');
  zoomAccess.set(access, { persona, family, expiresAt: Date.now() + 3599_000 });
  zoomRefresh.set(refresh, { persona, family, live: true });
  return send(res, 200, { access_token: access, token_type: 'bearer', refresh_token: refresh, expires_in: 3599, scope: ZOOM_SCOPES, api_url: zoomBase });
}

const endOf = (meeting) => new Date(Date.parse(meeting.start_time) + meeting.duration * 60_000).toISOString();
const transcriptFileId = (meeting) => `${meeting.id}-transcript`;

/** The WebVTT Zoom would serve for the meeting: a cue per line of the seed, the speaker in the text. */
function vttOf(meeting) {
  const cues = meeting.transcript.map(([start, end, speaker, text], index) => `${index + 1}\n${start} --> ${end}\n${speaker}: ${text}`);
  return `WEBVTT\n\n${cues.join('\n\n')}\n`;
}

/** A meeting as GET /users/me/recordings lists it: the transcript, and an audio file that is listed but never served. */
function zoomMeetingView(account, meeting) {
  return {
    uuid: meeting.uuid,
    id: meeting.id,
    account_id: 'stand-in-account',
    host_id: account.id,
    topic: meeting.topic,
    type: 2,
    start_time: meeting.start_time,
    timezone: meeting.timezone,
    duration: meeting.duration,
    total_size: 4096,
    recording_count: 2,
    share_url: `${zoomBase}/rec/share/${meeting.id}`,
    recording_files: [
      {
        id: transcriptFileId(meeting), meeting_id: meeting.uuid, recording_start: meeting.start_time, recording_end: endOf(meeting),
        file_type: 'TRANSCRIPT', file_extension: 'VTT', file_size: 2048, recording_type: 'audio_transcript', status: 'completed',
        download_url: `${zoomBase}/rec/download/${transcriptFileId(meeting)}`,
      },
      {
        id: `${meeting.id}-audio`, meeting_id: meeting.uuid, recording_start: meeting.start_time, recording_end: endOf(meeting),
        file_type: 'M4A', file_extension: 'M4A', file_size: 2048, recording_type: 'audio_only', status: 'completed',
        download_url: `${zoomBase}/rec/download/${meeting.id}-audio`,
      },
    ],
  };
}

const ZOOM_NOT_CONFIGURED = 'CRM_COPILOT_ZOOM_CLIENT_ID and CRM_COPILOT_ZOOM_CLIENT_SECRET are not set for the stand-in.';
const ZOOM_PAGE_SIZE_MAX = 300;

async function zoom(req, res) {
  const url = new URL(req.url, 'http://x');
  const route = `${req.method} ${url.pathname}`;

  if (url.pathname.startsWith('/oauth/') && !(config.zoom.clientId && config.zoom.clientSecret)) {
    return zoomPage(res, 503, 'Zoom stand-in - not configured', `<p>${esc(ZOOM_NOT_CONFIGURED)}</p>`);
  }

  // --- OAuth ---------------------------------------------------------------------------------

  if (route === 'GET /oauth/authorize') {
    const checked = zoomAuthorizeRequest(url.searchParams);
    if (checked.error) return zoomPage(res, 400, 'Zoom stand-in - bad request', `<p>${esc(checked.error)}</p>`);
    const hidden = ['client_id', 'response_type', 'redirect_uri', 'state', 'code_challenge', 'code_challenge_method']
      .map((name) => `<input type="hidden" name="${name}" value="${esc(url.searchParams.get(name) ?? '')}">`).join('');
    const button = (choice, label) => `<button name="choice" value="${choice}" style="font-size:1rem;padding:.6rem 1rem;margin:.3rem .3rem 0 0">${esc(label)}</button>`;
    return zoomPage(res, 200, 'Zoom stand-in — local dev, not real Zoom',
      '<h1>Authorize Scrooge CRM</h1>'
      + '<p>Scrooge CRM is asking to read your recordings, who attended your past meetings, and your Zoom profile. '
      + 'Pick which simulated Zoom account you are:</p>'
      + `<form method="post" action="/oauth/decision">${hidden}`
      + `${button('maya', 'Sign in as Maya Lim')}${button('ben', 'Sign in as Ben Koh')}${button('deny', 'Deny')}</form>`);
  }

  if (route === 'POST /oauth/decision') {
    const form = new URLSearchParams(await readBody(req));
    const checked = zoomAuthorizeRequest(form); // the hidden fields can be edited, so every one is checked again
    if (checked.error) return zoomPage(res, 400, 'Zoom stand-in - bad request', `<p>${esc(checked.error)}</p>`);
    const choice = form.get('choice') ?? '';
    const target = checked.redirect;
    if (choice === 'deny') {
      target.searchParams.set('error', 'access_denied');
    } else if (zoomAccounts.has(choice)) {
      const code = zoomToken('code');
      zoomCodes.set(code, { persona: choice, redirectUri: form.get('redirect_uri'), challenge: checked.challenge, expiresAt: Date.now() + 10 * 60_000, used: false });
      target.searchParams.set('code', code);
    } else {
      return zoomPage(res, 400, 'Zoom stand-in - bad request', '<p>Unknown choice.</p>');
    }
    if (checked.state) target.searchParams.set('state', checked.state);
    res.writeHead(302, { location: target.toString(), 'cache-control': 'no-store', 'x-stand-in': 'dev-simulated' });
    return res.end();
  }

  if (route === 'POST /oauth/token') {
    const form = new URLSearchParams(await readBody(req));
    if (!zoomBasicOk(req)) return send(res, 401, { reason: 'Invalid client_id or client_secret', error: 'invalid_client' }, { 'www-authenticate': 'Basic realm="zoom stand-in"' });

    if (form.get('grant_type') === 'authorization_code') {
      const grant = zoomCodes.get(form.get('code') ?? '');
      const invalid = () => send(res, 400, { reason: 'Invalid authorization code', error: 'invalid_grant' });
      if (!grant || grant.used || Date.now() > grant.expiresAt || grant.redirectUri !== form.get('redirect_uri')) return invalid();
      grant.used = true; // one-time: a failed PKCE attempt burns the code too
      if (createHash('sha256').update(form.get('code_verifier') ?? '').digest('base64url') !== grant.challenge) return invalid();
      return zoomIssueTokens(res, grant.persona, randomUUID());
    }
    if (form.get('grant_type') === 'refresh_token') {
      const old = zoomRefresh.get(form.get('refresh_token') ?? '');
      if (!old || !old.live) return send(res, 400, { reason: 'Invalid Token!', error: 'invalid_grant' });
      old.live = false; // Zoom rotates: this refresh token is dead the moment the new one is issued
      return zoomIssueTokens(res, old.persona, old.family);
    }
    return send(res, 400, { reason: 'Invalid grant_type', error: 'unsupported_grant_type' });
  }

  if (route === 'POST /oauth/revoke') {
    const form = new URLSearchParams(await readBody(req));
    if (!zoomBasicOk(req)) return send(res, 401, { reason: 'Invalid client_id or client_secret', error: 'invalid_client' });
    const token = form.get('token') ?? '';
    const family = (zoomRefresh.get(token) ?? zoomAccess.get(token))?.family;
    if (family) { // revoking either token ends the whole authorization, like Zoom
      for (const grant of zoomRefresh.values()) if (grant.family === family) grant.live = false;
      for (const [key, grant] of zoomAccess) if (grant.family === family) zoomAccess.delete(key);
    }
    return send(res, 200, { status: 'success' });
  }

  // --- the transcript download, which Zoom answers with a redirect to a presigned URL ---------------

  const download = url.pathname.match(/^\/rec\/download\/([^/]+)$/);
  if (req.method === 'GET' && download) {
    if (await zoomFault(res)) return;
    const account = zoomAccount(req, res);
    if (!account) return;
    const meeting = zoomSeed.meetings.find((m) => m.host === account.persona && transcriptFileId(m) === download[1]);
    if (!meeting) return send(res, 404, { code: 3301, message: 'This recording does not exist.' });
    const signed = zoomToken('file');
    zoomSigned.set(signed, { meeting, expiresAt: Date.now() + 5 * 60_000 });
    res.writeHead(302, { location: `${zoomBase}/rec/file/${signed}`, 'cache-control': 'no-store', 'x-stand-in': 'dev-simulated' });
    return res.end();
  }

  const file = url.pathname.match(/^\/rec\/file\/([^/]+)$/);
  if (req.method === 'GET' && file) {
    // A presigned URL carries its own authorization, and a storage host refuses a request that brings a second one.
    // Refusing it here is what proves the copilot does not forward the Zoom token to the redirect target.
    if (req.headers.authorization) return send(res, 400, { code: 400, message: 'Only one auth mechanism allowed: this URL is presigned (stand-in).' });
    const signed = zoomSigned.get(file[1]);
    zoomSigned.delete(file[1]); // one time
    if (!signed || Date.now() > signed.expiresAt) return send(res, 403, { code: 403, message: 'This download link has expired or was already used (stand-in).' });
    res.writeHead(200, { 'content-type': 'text/vtt; charset=utf-8', 'cache-control': 'no-store', 'x-stand-in': 'dev-simulated' });
    return res.end(vttOf(signed.meeting));
  }

  const share = url.pathname.match(/^\/rec\/share\/([^/]+)$/);
  if (req.method === 'GET' && share) {
    const meeting = zoomSeed.meetings.find((m) => String(m.id) === share[1]);
    if (!meeting) return zoomPage(res, 404, 'Zoom stand-in - not found', '<p>No such recording.</p>');
    return zoomPage(res, 200, 'Zoom stand-in - shared recording',
      `<h1>${esc(meeting.topic)}</h1><p>${esc(meeting.start_time)} - ${meeting.duration} min</p><pre style="white-space:pre-wrap">${esc(vttOf(meeting))}</pre>`);
  }

  // --- the Zoom API (/v2): Bearer-checked, and each account sees only its own meetings --------------

  if (!url.pathname.startsWith('/v2/')) return send(res, 404, { code: 404, message: 'Not provided by the Zoom stand-in.' });
  if (await zoomFault(res)) return;
  const account = zoomAccount(req, res);
  if (!account) return;
  const mine = zoomSeed.meetings.filter((m) => m.host === account.persona);

  if (route === 'GET /v2/users/me') {
    return send(res, 200, {
      id: account.id, first_name: account.first_name, last_name: account.last_name, display_name: `${account.first_name} ${account.last_name}`,
      email: account.email, type: 2, status: 'active', account_id: 'stand-in-account',
    });
  }

  if (route === 'GET /v2/users/me/recordings') {
    const from = url.searchParams.get('from') ?? '';
    const to = url.searchParams.get('to') ?? '';
    const isDay = (value) => /^\d{4}-\d{2}-\d{2}$/.test(value) && !Number.isNaN(Date.parse(`${value}T00:00:00Z`));
    if (!isDay(from) || !isDay(to)) return send(res, 400, { code: 300, message: 'Invalid field: from and to must be dates in yyyy-MM-dd.' });
    const limit = new Date(`${from}T00:00:00Z`);
    limit.setUTCMonth(limit.getUTCMonth() + 1);
    if (Date.parse(`${to}T00:00:00Z`) > limit.getTime() || to < from) {
      return send(res, 400, { code: 300, message: 'The date range defined by from and to should only be one month.' });
    }
    const size = Math.min(Number.parseInt(url.searchParams.get('page_size') ?? '30', 10) || 30, ZOOM_PAGE_SIZE_MAX);
    const offset = Number.parseInt(safeDecode(Buffer.from(url.searchParams.get('next_page_token') ?? '', 'base64url').toString()) || '0', 10) || 0;
    const inRange = mine
      .filter((m) => m.start_time.slice(0, 10) >= from && m.start_time.slice(0, 10) <= to)
      .sort((a, b) => b.start_time.localeCompare(a.start_time));
    const next = offset + size < inRange.length ? Buffer.from(String(offset + size)).toString('base64url') : '';
    return send(res, 200, {
      from, to, page_size: size, total_records: inRange.length, next_page_token: next,
      meetings: inRange.slice(offset, offset + size).map((m) => zoomMeetingView(account, m)),
    });
  }

  const participants = url.pathname.match(/^\/v2\/past_meetings\/([^/]+)\/participants$/);
  if (req.method === 'GET' && participants) {
    const once = safeDecode(participants[1]);
    const twice = safeDecode(once);
    // A uuid that needs double encoding is found only when it was double encoded, as on real Zoom: a single
    // encoding decodes straight back to the uuid at the first step, so it must not be accepted at the second.
    const meeting = mine.find((m) => (needsDoubleEncoding(m.uuid) ? once !== m.uuid && twice === m.uuid : once === m.uuid));
    if (!meeting) return send(res, 404, { code: 3001, message: 'Meeting does not exist or is not this account\'s.' });
    const people = meeting.participants.map((person, index) => ({
      id: `stand-in-participant-${index}`, name: person.name, user_id: '', user_email: person.user_email,
      join_time: meeting.start_time, leave_time: endOf(meeting), duration: meeting.duration * 60,
    }));
    return send(res, 200, { page_count: 1, page_size: ZOOM_PAGE_SIZE_MAX, total_records: people.length, next_page_token: '', participants: people });
  }

  return send(res, 404, { code: 404, message: 'Not provided by the Zoom stand-in.' });
}

// --- start ---------------------------------------------------------------------------------

const listeners = [
  ['identity (Cognito stand-in: JWKS, /oauth2/token, /dev/*)', config.ports.identity, identity],
  ['user-management (/api/v1/me)', config.ports.user, userManagement],
  ['client-management', config.ports.client, clientManagement],
  ['account-management', config.ports.account, accountManagement],
  ['transaction service', config.ports.transaction, transactionService],
  ['zoom (OAuth, /v2 recordings and participants, transcript downloads)', config.ports.zoom, zoom],
];

for (const [name, port, handler] of listeners) {
  const server = createServer((req, res) => {
    handler(req, res).catch((error) => {
      console.error(`[stand-in] ${name}: ${error.message}`);
      if (!res.headersSent) problem(req, res, 500, 'internal-error', 'An unexpected error occurred');
    });
  });
  server.on('error', (error) => { console.error(`Cannot listen on ${config.host}:${port} (${name}): ${error.message}`); process.exit(1); });
  server.listen(port, config.host, () => console.log(`  ${config.host}:${port}  ${name}`));
}

console.log(`\nLOCAL STAND-IN - simulated Cognito + CRM services. Issuer ${config.issuer}`);
console.log(`Data provenance: ${seed.provenance}\n`);
if (!config.machine.clientSecret) console.log('NOTE: CRM_COPILOT_MACHINE_CLIENT_SECRET is not set, so /oauth2/token refuses requests (the copilot cannot read transactions).\n');
if (!(config.zoom.clientId && config.zoom.clientSecret)) console.log(`NOTE: ${ZOOM_NOT_CONFIGURED} Zoom sign-in is refused until they are.\n`);
console.log(`Zoom data provenance: ${zoomSeed.provenance}\n`);

// Local stand-in for the services Feature 5 depends on but which are not available without AWS
// or are not finished yet: Cognito (token issuer + JWKS + client-credentials), user-management
// (/me), client-management, account-management and the transaction service.
//
//   node services/meeting-copilot/dev/server.mjs
//
// It speaks the REAL contracts (see dev/contract-check.mjs) and applies the real services'
// auth rules, so the copilot runs unchanged: only its environment variables point here.
// All data is seed data labelled [DEV SEED]; nothing is invented at request time.
//
// LOCAL DEVELOPMENT ONLY: binds 127.0.0.1, refuses to run inside AWS-managed runtimes.

import { createServer } from 'node:http';
import { config, HUMAN_SCOPES, loadSeed, mintHumanToken, mintMachineToken, scopesOf, signingKey, verifyToken } from './lib.mjs';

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
const faults = { user: 'ok', client: 'ok', account: 'ok', transaction: 'ok' }; // ok | unavailable | slow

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
    .map(({ actor: key, ...e }) => ({ ...e, actorId: usersByKey.get(key).id, correlationId: null }))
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
    if (!(body.service in faults) || !['ok', 'unavailable', 'slow'].includes(body.mode)) return send(res, 400, { error: 'service must be one of user|client|account|transaction, mode ok|unavailable|slow' });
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

// --- start ---------------------------------------------------------------------------------

const listeners = [
  ['identity (Cognito stand-in: JWKS, /oauth2/token, /dev/*)', config.ports.identity, identity],
  ['user-management (/api/v1/me)', config.ports.user, userManagement],
  ['client-management', config.ports.client, clientManagement],
  ['account-management', config.ports.account, accountManagement],
  ['transaction service', config.ports.transaction, transactionService],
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

// Shared pieces of the local CRM/identity stand-in: configuration, the dev signing key,
// Cognito-shaped access tokens, and token verification. Zero dependencies (Node >= 20).
//
// LOCAL DEVELOPMENT ONLY. This directory is outside src/ and is never copied into the
// service image (see ../Dockerfile). Nothing under src/main knows this exists: the copilot
// is pointed here purely through the same environment variables it uses for real Cognito.

import { createHash, createPrivateKey, createPublicKey, createSign, createVerify, generateKeyPairSync, randomUUID } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

export const DEV_DIR = dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = join(DEV_DIR, '..', '..', '..');

/** Loads the repo-root .env (the same file run-local.ps1 loads) without overriding real environment variables. */
function loadDotEnv() {
  const file = join(REPO_ROOT, '.env');
  if (!existsSync(file)) return;
  for (const raw of readFileSync(file, 'utf8').split(/\r?\n/)) {
    const line = raw.trim();
    if (!line || line.startsWith('#')) continue;
    const eq = line.indexOf('=');
    if (eq < 0) continue;
    const key = line.slice(0, eq).trim();
    if (!(key in process.env)) process.env[key] = line.slice(eq + 1).trim();
  }
}
loadDotEnv();

const int = (name, fallback) => Number.parseInt(process.env[name] ?? '', 10) || fallback;

export const config = {
  host: '127.0.0.1', // never anything else: see server.mjs
  ports: {
    identity: int('STAND_IN_IDENTITY_PORT', 9099),
    user: int('STAND_IN_USER_PORT', 8081),
    client: int('STAND_IN_CLIENT_PORT', 8082),
    account: int('STAND_IN_ACCOUNT_PORT', 8083),
    transaction: int('STAND_IN_TRANSACTION_PORT', 8085),
    zoom: int('STAND_IN_ZOOM_PORT', 9098),
  },
  // 127.0.0.1, not "localhost": the stand-in listens on IPv4 only, and a JVM may resolve localhost to ::1 first.
  issuer: process.env.STAND_IN_ISSUER ?? `http://127.0.0.1:${int('STAND_IN_IDENTITY_PORT', 9099)}`,
  appClientId: process.env.STAND_IN_APP_CLIENT_ID ?? 'scrooge-web-dev',
  legalEntityId: process.env.STAND_IN_LEGAL_ENTITY_ID ?? 'sg',
  machine: {
    clientId: process.env.CRM_COPILOT_MACHINE_CLIENT_ID ?? 'crm-copilot-service-dev',
    clientSecret: process.env.CRM_COPILOT_MACHINE_CLIENT_SECRET ?? '',
    scope: process.env.CRM_COPILOT_MACHINE_SCOPE ?? 'transaction-management/read',
  },
  // The Zoom stand-in's OAuth app. The same names the copilot reads, so one .env configures both sides.
  zoom: {
    clientId: process.env.CRM_COPILOT_ZOOM_CLIENT_ID ?? '',
    clientSecret: process.env.CRM_COPILOT_ZOOM_CLIENT_SECRET ?? '',
  },
  // The one client with a real address: lets the real Gmail/Calendar connectors find something to match.
  devClientEmail: process.env.DEV_CLIENT_EMAIL ?? 'amelia.tan.dev-seed@example.invalid',
  inactivityMs: 30 * 60 * 1000, // user-management: confirmed project settings (30m inactivity, 8h absolute)
  absoluteMs: 8 * 60 * 60 * 1000,
};

export const HUMAN_SCOPES = [
  'aws.cognito.signin.user.admin',
  'client-management/clients.read',
  'client-management/clients.write',
  'accounts.read',
  'accounts.write',
];

// --- signing key ---------------------------------------------------------------------------

const KEY_DIR = join(DEV_DIR, '.keys');
const KEY_FILE = join(KEY_DIR, 'private.pem');

function loadOrCreateKey() {
  if (!existsSync(KEY_FILE)) {
    mkdirSync(KEY_DIR, { recursive: true });
    const { privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
    writeFileSync(KEY_FILE, privateKey.export({ type: 'pkcs8', format: 'pem' }), { mode: 0o600 });
  }
  const privateKey = createPrivateKey(readFileSync(KEY_FILE));
  const publicKey = createPublicKey(privateKey);
  const jwk = publicKey.export({ format: 'jwk' });
  const kid = createHash('sha256').update(jwk.n).digest('base64url').slice(0, 16);
  return { privateKey, publicKey, jwk: { ...jwk, kid, alg: 'RS256', use: 'sig' }, kid };
}

export const signingKey = loadOrCreateKey();

// --- tokens --------------------------------------------------------------------------------

const b64 = (value) => Buffer.from(typeof value === 'string' ? value : JSON.stringify(value)).toString('base64url');

function sign(payload, key = signingKey) {
  const head = b64({ alg: 'RS256', typ: 'JWT', kid: key.kid });
  const body = b64(payload);
  const signer = createSign('RSA-SHA256');
  signer.update(`${head}.${body}`);
  return `${head}.${body}.${signer.sign(key.privateKey).toString('base64url')}`;
}

/** An access token shaped like Cognito's: token_use=access, client_id, scope, origin_jti, auth_time, ... */
export function mintHumanToken(user, { scopes = HUMAN_SCOPES, ttlSeconds = 12 * 3600, now = Math.floor(Date.now() / 1000) } = {}) {
  return sign({
    sub: user.id,
    iss: config.issuer,
    client_id: config.appClientId,
    origin_jti: randomUUID(),
    event_id: randomUUID(),
    token_use: 'access',
    scope: scopes.join(' '),
    auth_time: now,
    iat: now,
    exp: now + ttlSeconds,
    jti: randomUUID(),
    username: user.id,
    version: 2,
    'custom:legal_entity_id': config.legalEntityId,
  });
}

/** A client-credentials token: Cognito sets sub to the client id and carries no origin_jti / auth_time. */
export function mintMachineToken(clientId, scope, ttlSeconds = 3600, now = Math.floor(Date.now() / 1000)) {
  return sign({
    sub: clientId,
    iss: config.issuer,
    client_id: clientId,
    token_use: 'access',
    scope,
    iat: now,
    exp: now + ttlSeconds,
    jti: randomUUID(),
    version: 2,
  });
}

/** Signature, issuer, expiry, token_use. Throws on any failure; the caller maps that to 401. */
export function verifyToken(token) {
  const parts = token.split('.');
  if (parts.length !== 3) throw new Error('malformed');
  const header = JSON.parse(Buffer.from(parts[0], 'base64url').toString());
  if (header.alg !== 'RS256' || header.kid !== signingKey.kid) throw new Error('unknown key');
  const verifier = createVerify('RSA-SHA256');
  verifier.update(`${parts[0]}.${parts[1]}`);
  if (!verifier.verify(signingKey.publicKey, Buffer.from(parts[2], 'base64url'))) throw new Error('bad signature');
  const claims = JSON.parse(Buffer.from(parts[1], 'base64url').toString());
  const now = Math.floor(Date.now() / 1000);
  if (claims.iss !== config.issuer) throw new Error('wrong issuer');
  if (typeof claims.exp !== 'number' || claims.exp <= now) throw new Error('expired');
  if (claims.token_use !== 'access') throw new Error('not an access token');
  return claims;
}

export const scopesOf = (claims) => new Set(String(claims.scope ?? '').split(/\s+/).filter(Boolean));

// --- seed ----------------------------------------------------------------------------------

export function loadSeed() {
  const seed = JSON.parse(readFileSync(join(DEV_DIR, 'seed.json'), 'utf8'));
  for (const client of seed.clients) {
    if (client.email === '$DEV_CLIENT_EMAIL') client.email = config.devClientEmail;
  }
  return seed;
}

/** The simulated Zoom accounts and recorded meetings; the client's address is filled in like seed.json's. */
export function loadZoomSeed() {
  const seed = JSON.parse(readFileSync(join(DEV_DIR, 'zoom-seed.json'), 'utf8'));
  for (const meeting of seed.meetings) {
    for (const person of meeting.participants) {
      if (person.user_email === '$DEV_CLIENT_EMAIL') person.user_email = config.devClientEmail;
    }
  }
  return seed;
}

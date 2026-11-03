// Provider authentication adapter for the static application.
//
// This is the whole browser-side authentication boundary. It speaks the Cognito public-client
// authorization-code + PKCE flow directly (no client secret, no CRM password database) and exposes
// typed operations: start sign-in, complete a callback, read a usable access token, recover the
// provider session, and build a provider logout URL.
//
// ── Token lifecycle (explicit; reviewed before the login milestone is accepted) ────────────────
//
// * Credential isolation. The access token and refresh token are held **in memory only** (module
//   closure). They are never written to localStorage, sessionStorage, IndexedDB, the URL, logs or
//   saved results, and never appear in a query string.
// * PKCE transaction state. The code verifier, `state` and intended return path for one attempt are
//   the only data this adapter persists, in `sessionStorage`, under a short, fixed TTL (default 10
//   minutes). The entry is removed the moment the callback is processed, so a callback is single-use
//   and cannot be replayed. None of it is a credential.
// * Access-token expiry. `expiresAt` is derived from the token response `expires_in`. The adapter is
//   treated as unauthenticated once expired; HTTP callers must refresh before use.
// * Refresh. A refresh replaces the access token and its expiry but keeps the original refresh token
//   and **never** resets the original authentication time. The backend reads `auth_time`/`origin_jti`
//   from the token itself, so background refresh can neither extend the inactivity deadline nor the
//   absolute session lifetime on the server.
// * Reload. Because nothing durable is stored, a full page reload starts with no tokens. `recover()`
//   therefore returns false unless a refresh token is still in memory, and the app deliberately
//   cannot recover credentials directly. The session boundary may use a non-sensitive same-tab
//   hint to start a fresh authorization-code exchange with Cognito, followed by a backend profile
//   check. Both backend services remain stateless resource servers.
// * Sign-out. `clear()` drops in-memory tokens; `providerLogoutUrl()` ends the provider session.
//   Current-family logout is not global logout.

import { codeChallengeS256, randomState, randomVerifier } from './pkce';
import type { RuntimeConfig } from '@/runtime-config';

export const SIGN_IN_PATH = '/sign-in';
export const SIGN_IN_CALLBACK_PATH = '/sign-in/callback';
export const SIGNED_OUT_PATH = '/signed-out';

const TRANSACTION_PREFIX = 'crm.pkce.';
const DEFAULT_TRANSACTION_TTL_MS = 10 * 60 * 1000;

export type ProviderErrorCode =
  | 'not-configured'
  | 'invalid-return-path'
  | 'denied'
  | 'login-required'
  | 'invalid-callback'
  | 'state-mismatch'
  | 'expired-transaction'
  | 'exchange-failed'
  | 'network-error';

export class ProviderError extends Error {
  readonly code: ProviderErrorCode;
  readonly returnTo?: string;

  constructor(code: ProviderErrorCode, message: string, returnTo?: string) {
    super(message);
    this.name = 'ProviderError';
    this.code = code;
    this.returnTo = returnTo;
  }
}

export interface ProviderConfig {
  /** Cognito issuer, e.g. `https://cognito-idp.ap-southeast-1.amazonaws.com/<poolId>`. */
  issuer: string;
  /** Cognito hosted-UI domain, e.g. `https://<prefix>.auth.ap-southeast-1.amazoncognito.com`. */
  domain: string;
  clientId: string;
  scopes: string[];
  /** Absolute callback URL registered on the app client. */
  redirectUri: string;
  /** Absolute post-logout redirect URL registered on the app client. */
  logoutUri: string;
}

export interface ProviderTokens {
  accessToken: string;
  refreshToken: string | null;
  /** Epoch milliseconds; the adapter is unauthenticated at or after this instant. */
  expiresAt: number;
}

/** Only non-sensitive, short-lived PKCE transaction state is ever persisted. */
export interface TransactionStorage {
  get(key: string): string | null;
  set(key: string, value: string): void;
  remove(key: string): void;
}

export interface AuthProvider {
  /** Creates a PKCE transaction and returns the provider authorize URL to navigate to. */
  beginSignIn(returnTo: string, options?: { reauthenticate?: boolean; silent?: boolean }): Promise<{ authorizeUrl: string }>;
  /** Validates and consumes a callback, exchanging the code for tokens. Returns the saved return path. */
  completeSignIn(callbackUrl: string): Promise<{ returnTo: string; silent: boolean }>;
  accessToken(): string | null;
  isAuthenticated(): boolean;
  /** Exchanges the refresh token for a fresh access token. Preserves the original auth time. */
  refresh(): Promise<boolean>;
  /** True when a usable token already exists or one could be refreshed from memory. */
  recover(): Promise<boolean>;
  /** Drops all in-memory credentials. */
  clear(): void;
  /** Provider logout URL that ends the provider session. */
  providerLogoutUrl(): string;
  /** The original authentication instant (epoch seconds) for display only; never an authorization input. */
  authTime(): number | null;
}

/**
 * A return path is only ever an origin-relative path. Absolute URLs, protocol-relative URLs and
 * backslash tricks are rejected so a crafted `state` entry cannot become an open redirect.
 */
export function isSafeReturnPath(path: string): boolean {
  return path.startsWith('/') && !path.startsWith('//') && !path.includes('\\');
}

function inMemoryStorage(): TransactionStorage {
  const map = new Map<string, string>();
  return {
    get: (key) => map.get(key) ?? null,
    set: (key, value) => void map.set(key, value),
    remove: (key) => void map.delete(key),
  };
}

function defaultStorage(): TransactionStorage {
  const storage = (globalThis as { sessionStorage?: Storage }).sessionStorage;
  if (storage) {
    return {
      get: (key) => storage.getItem(key),
      set: (key, value) => storage.setItem(key, value),
      remove: (key) => storage.removeItem(key),
    };
  }
  return inMemoryStorage();
}

/** Display-only claim read. Never used to decide authorization. */
function decodeClaim(token: string, claim: string): unknown {
  const segment = token.split('.')[1];
  if (!segment) return null;
  try {
    const normalized = segment.replace(/-/g, '+').replace(/_/g, '/');
    const padded = normalized + '='.repeat((4 - (normalized.length % 4)) % 4);
    const payload = JSON.parse(atob(padded)) as Record<string, unknown>;
    return payload[claim] ?? null;
  } catch {
    return null;
  }
}

interface TokenResponse {
  access_token?: string;
  refresh_token?: string;
  expires_in?: number;
  error?: string;
  error_description?: string;
}

export interface CognitoProviderDeps {
  config: ProviderConfig;
  fetchImpl?: typeof fetch;
  storage?: TransactionStorage;
  now?: () => number;
  transactionTtlMs?: number;
}

export function createCognitoProvider(deps: CognitoProviderDeps): AuthProvider {
  const { config } = deps;
  const fetchImpl = deps.fetchImpl ?? globalThis.fetch;
  const storage = deps.storage ?? defaultStorage();
  const now = deps.now ?? (() => Date.now());
  const ttl = deps.transactionTtlMs ?? DEFAULT_TRANSACTION_TTL_MS;

  let tokens: ProviderTokens | null = null;

  function requireConfigured(): void {
    if (!config.domain || !config.clientId || !config.issuer) {
      throw new ProviderError('not-configured', 'The identity provider is not configured for this environment.');
    }
  }

  async function exchange(body: URLSearchParams): Promise<TokenResponse> {
    let response: Response;
    try {
      response = await fetchImpl(`${config.domain}/oauth2/token`, {
        method: 'POST',
        headers: { 'content-type': 'application/x-www-form-urlencoded' },
        body,
      });
    } catch {
      throw new ProviderError('network-error', 'The identity provider could not be reached.');
    }
    const payload = (await response.json().catch(() => ({}))) as TokenResponse;
    if (!response.ok) {
      throw new ProviderError(
        'exchange-failed',
        payload.error_description ?? payload.error ?? 'The identity provider rejected the request.',
      );
    }
    return payload;
  }

  function storeTokenResponse(payload: TokenResponse, previousRefreshToken: string | null): void {
    if (!payload.access_token) {
      throw new ProviderError('exchange-failed', 'The identity provider returned no access token.');
    }
    tokens = {
      accessToken: payload.access_token,
      // Cognito does not always rotate the refresh token; keep the existing one when it does not.
      refreshToken: payload.refresh_token ?? previousRefreshToken,
      expiresAt: now() + (payload.expires_in ?? 0) * 1000,
    };
  }

  return {
    async beginSignIn(returnTo: string, options?: { reauthenticate?: boolean; silent?: boolean }) {
      requireConfigured();
      if (!isSafeReturnPath(returnTo)) {
        throw new ProviderError('invalid-return-path', 'The requested return location is not a safe in-app path.');
      }
      const verifier = randomVerifier();
      const challenge = await codeChallengeS256(verifier);
      const state = randomState();
      storage.set(
        `${TRANSACTION_PREFIX}${state}`,
        JSON.stringify({ verifier, returnTo, createdAt: now(), silent: options?.silent === true }),
      );

      const url = new URL(`${config.domain}/oauth2/authorize`);
      url.searchParams.set('client_id', config.clientId);
      url.searchParams.set('response_type', 'code');
      if (options?.silent) url.searchParams.set('prompt', 'none');
      else if (options?.reauthenticate) url.searchParams.set('prompt', 'login');
      url.searchParams.set('scope', config.scopes.join(' '));
      url.searchParams.set('redirect_uri', config.redirectUri);
      url.searchParams.set('code_challenge', challenge);
      url.searchParams.set('code_challenge_method', 'S256');
      url.searchParams.set('state', state);
      return { authorizeUrl: url.toString() };
    },

    async completeSignIn(callbackUrl: string) {
      requireConfigured();
      let url: URL;
      try {
        url = new URL(callbackUrl);
      } catch {
        throw new ProviderError('invalid-callback', 'The callback URL is malformed.');
      }

      const denied = url.searchParams.get('error');
      if (denied && denied !== 'login_required') {
        throw new ProviderError('denied', url.searchParams.get('error_description') ?? `Sign-in was not completed (${denied}).`);
      }

      const code = url.searchParams.get('code');
      const state = url.searchParams.get('state');
      if ((!code && !denied) || !state) {
        throw new ProviderError('invalid-callback', 'The callback is missing its code or state.');
      }

      const key = `${TRANSACTION_PREFIX}${state}`;
      const raw = storage.get(key);
      // Consume the transaction before validating it, so a callback can never be replayed.
      storage.remove(key);
      if (!raw) {
        throw new ProviderError('state-mismatch', 'This sign-in attempt is unknown or was already completed.');
      }

      let transaction: { verifier: string; returnTo: string; createdAt: number; silent?: boolean };
      try {
        transaction = JSON.parse(raw);
      } catch {
        throw new ProviderError('invalid-callback', 'The stored sign-in attempt is unreadable.');
      }
      if (now() - transaction.createdAt > ttl) {
        throw new ProviderError('expired-transaction', 'This sign-in attempt expired. Please start again.');
      }
      if (!isSafeReturnPath(transaction.returnTo)) {
        throw new ProviderError('invalid-return-path', 'The saved return location is not a safe in-app path.');
      }

      if (denied) {
        if (transaction.silent) {
          throw new ProviderError('login-required', 'Sign in again to continue.', transaction.returnTo);
        }
        throw new ProviderError('denied', 'Sign in again to continue.');
      }
      if (!code) throw new ProviderError('invalid-callback', 'The callback is missing its code.');

      const payload = await exchange(
        new URLSearchParams({
          grant_type: 'authorization_code',
          client_id: config.clientId,
          code,
          code_verifier: transaction.verifier,
          redirect_uri: config.redirectUri,
        }),
      );
      storeTokenResponse(payload, null);
      return { returnTo: transaction.returnTo, silent: transaction.silent === true };
    },

    accessToken() {
      return tokens?.accessToken ?? null;
    },

    isAuthenticated() {
      return tokens !== null && now() < tokens.expiresAt;
    },

    async refresh() {
      if (!tokens?.refreshToken) return false;
      const refreshToken = tokens.refreshToken;
      try {
        const payload = await exchange(
          new URLSearchParams({ grant_type: 'refresh_token', client_id: config.clientId, refresh_token: refreshToken }),
        );
        storeTokenResponse(payload, refreshToken);
        return true;
      } catch {
        // A refresh that cannot complete leaves no usable credential behind.
        tokens = null;
        return false;
      }
    },

    async recover() {
      if (this.isAuthenticated()) return true;
      return this.refresh();
    },

    clear() {
      tokens = null;
    },

    providerLogoutUrl() {
      requireConfigured();
      const url = new URL(`${config.domain}/logout`);
      url.searchParams.set('client_id', config.clientId);
      url.searchParams.set('logout_uri', config.logoutUri);
      return url.toString();
    },

    authTime() {
      if (!tokens) return null;
      const value = decodeClaim(tokens.accessToken, 'auth_time');
      return typeof value === 'number' ? value : null;
    },
  };
}

/** Builds a provider config from the immutable runtime config plus this origin. */
export function cognitoProviderConfig(config: RuntimeConfig, origin: string): ProviderConfig {
  return {
    issuer: `https://cognito-idp.${config.awsRegion}.amazonaws.com/${config.cognitoUserPoolId}`,
    domain: config.cognitoDomain,
    clientId: config.cognitoClientId,
    scopes: config.cognitoScopes.split(/\s+/).filter(Boolean),
    redirectUri: `${origin}${SIGN_IN_CALLBACK_PATH}`,
    logoutUri: `${origin}${SIGNED_OUT_PATH}`,
  };
}

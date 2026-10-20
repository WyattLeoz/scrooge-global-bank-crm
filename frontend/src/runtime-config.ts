// Environment configuration for the immutable static build. The build is produced once and the
// deployment supplies `/runtime-config.json` at startup; nothing environment-specific is compiled in.

export interface RuntimeConfig {
  environment: string;
  /** Origin-relative base for public APIs. Default `/api`; never ends with a slash. */
  apiBaseUrl: string;
  awsRegion: string;
  cognitoClientId: string;
  cognitoUserPoolId: string;
  /** Cognito hosted-UI domain, e.g. `https://<prefix>.auth.<region>.amazoncognito.com`. Empty disables sign-in. */
  cognitoDomain: string;
  /** Space-separated OAuth scopes the public client requests. */
  cognitoScopes: string;
}

export class RuntimeConfigError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'RuntimeConfigError';
  }
}

export const DEFAULT_RUNTIME_CONFIG: RuntimeConfig = {
  environment: 'local',
  apiBaseUrl: '/api',
  awsRegion: 'ap-southeast-1',
  cognitoClientId: '',
  cognitoUserPoolId: '',
  cognitoDomain: '',
  cognitoScopes: 'openid email profile',
};

export const RUNTIME_CONFIG_PATH = '/runtime-config.json';

function requireString(raw: Record<string, unknown>, key: string, fallback: string): string {
  const value = raw[key];
  if (value === undefined) return fallback;
  if (typeof value !== 'string') throw new RuntimeConfigError(`runtime config field "${key}" must be a string`);
  return value;
}

/** Parses and validates the raw `/runtime-config.json` payload. Throws {@link RuntimeConfigError} on any invalid field. */
export function parseRuntimeConfig(raw: unknown): RuntimeConfig {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) {
    throw new RuntimeConfigError('runtime config must be a JSON object');
  }
  const record = raw as Record<string, unknown>;

  const environment = requireString(record, 'environment', DEFAULT_RUNTIME_CONFIG.environment);
  if (environment === '') throw new RuntimeConfigError('runtime config field "environment" must not be empty');

  const apiBaseUrl = requireString(record, 'apiBaseUrl', DEFAULT_RUNTIME_CONFIG.apiBaseUrl).replace(/\/+$/, '');
  if (apiBaseUrl === '') throw new RuntimeConfigError('runtime config field "apiBaseUrl" must not be empty');
  if (!apiBaseUrl.startsWith('/') && !/^https?:\/\//.test(apiBaseUrl)) {
    throw new RuntimeConfigError('runtime config field "apiBaseUrl" must be origin-relative or an http(s) URL');
  }

  return {
    environment,
    apiBaseUrl,
    awsRegion: requireString(record, 'awsRegion', DEFAULT_RUNTIME_CONFIG.awsRegion),
    cognitoClientId: requireString(record, 'cognitoClientId', DEFAULT_RUNTIME_CONFIG.cognitoClientId),
    cognitoUserPoolId: requireString(record, 'cognitoUserPoolId', DEFAULT_RUNTIME_CONFIG.cognitoUserPoolId),
    cognitoDomain: requireString(record, 'cognitoDomain', DEFAULT_RUNTIME_CONFIG.cognitoDomain).replace(/\/+$/, ''),
    cognitoScopes: requireString(record, 'cognitoScopes', DEFAULT_RUNTIME_CONFIG.cognitoScopes),
  };
}

/** Loads and validates `/runtime-config.json`. A missing file falls back to safe defaults. */
export async function loadRuntimeConfig(fetchImpl: typeof fetch = fetch): Promise<RuntimeConfig> {
  let raw: unknown;
  try {
    const response = await fetchImpl(RUNTIME_CONFIG_PATH, { cache: 'no-store' });
    if (!response.ok) return { ...DEFAULT_RUNTIME_CONFIG };
    raw = await response.json();
  } catch {
    return { ...DEFAULT_RUNTIME_CONFIG };
  }
  return parseRuntimeConfig(raw);
}

let currentConfig: RuntimeConfig = { ...DEFAULT_RUNTIME_CONFIG };

export async function initializeRuntimeConfig(): Promise<void> {
  currentConfig = await loadRuntimeConfig();
}

export function getRuntimeConfig(): RuntimeConfig {
  return currentConfig;
}

/** Accept both surface-relative and legacy /api-prefixed operation paths. */
export function apiUrl(path: string): string {
  const base = currentConfig.apiBaseUrl.replace(/\/+$/, '');
  const route = path === '/api' ? '' : path.startsWith('/api/') ? path.slice(4) : path;
  return `${base}${route.startsWith('/') ? route : `/${route}`}`;
}

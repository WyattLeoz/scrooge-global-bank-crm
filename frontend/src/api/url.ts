// URL composition for the static frontend. A configured base such as `/api` must never produce
// `/api/api/v1/...`: operation wrappers always pass a surface-relative `/v1/...` path, and this
// module joins it to the correct base exactly once.

export type QueryValue = string | number | boolean | undefined | null;

export function normalizeBase(base: string): string {
  const trimmed = base.trim().replace(/\/+$/, '');
  return trimmed;
}

/** Joins an origin-relative or absolute base with a `/`-prefixed path, collapsing the boundary slash. */
export function joinUrl(base: string, path: string): string {
  const normalizedBase = normalizeBase(base);
  const normalizedPath = path.startsWith('/') ? path : `/${path}`;
  if (normalizedBase === '') return normalizedPath;
  return `${normalizedBase}${normalizedPath}`;
}

export function buildQueryString(query?: Record<string, QueryValue>): string {
  if (!query) return '';
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query)) {
    if (value === undefined || value === null || value === '') continue;
    params.set(key, String(value));
  }
  const qs = params.toString();
  return qs ? `?${qs}` : '';
}

export function buildUrl(base: string, path: string, query?: Record<string, QueryValue>): string {
  return joinUrl(base, path) + buildQueryString(query);
}

// Same-origin public routing for the static frontend.
//
// Browsers only ever call origin-relative `/api/v1/...` paths. The dev proxy (vite.config.ts), the
// static-host harness (scripts/static-host.mjs) and, in production, the gateway each forward a path
// to the service that owns it. This module is the single executable description of that split.
//
// Order is significant: User Management's more specific prefixes are listed first, and the dev proxy
// selects the first matching context in definition order.

export const SERVICE = Object.freeze({
  USER_MANAGEMENT: 'user-management',
  CLIENT_MANAGEMENT: 'client-management',
  ENGAGEMENT_OUTREACH: 'engagement-outreach',
});

// User Management owns identity, staff administration, audit reads and the public password reset.
export const USER_MANAGEMENT_PATH_PREFIXES = Object.freeze([
  '/api/v1/me',
  '/api/v1/users',
  '/api/v1/audit-events',
  '/api/v1/password-reset-requests',
  '/api/v1/password-reset-completions',
]);

// Client Management (consolidated Client + Account + Transaction) owns the remaining public
// business API. `/api/v1` is the catch-all for authorized Agent work. `/actuator` is an
// operations-only local convenience and is not part of the end-user application.
export const CLIENT_MANAGEMENT_PATH_PREFIXES = Object.freeze([
  '/api/v1/clients',
  '/api/v1/accounts',
  '/api/v1/transactions',
  '/api/v1',
  '/actuator',
]);

function matchesPrefix(pathname, prefix) {
  return pathname === prefix || pathname.startsWith(`${prefix}/`);
}

/** Which service owns a browser-visible path. Unknown `/api` paths default to Client Management. */
export function classifyServicePath(pathname) {
  // Engagement & Outreach also serves the merged Follow-ups board, outside its own base path.
  if (matchesPrefix(pathname, '/api/v1/outreach') || matchesPrefix(pathname, '/api/v1/follow-ups')) {
    return SERVICE.ENGAGEMENT_OUTREACH;
  }
  if (USER_MANAGEMENT_PATH_PREFIXES.some((prefix) => matchesPrefix(pathname, prefix))) {
    return SERVICE.USER_MANAGEMENT;
  }
  return SERVICE.CLIENT_MANAGEMENT;
}

/** The upstream origin a pathname must be proxied to. */
export function resolveServiceOrigin(pathname, origins) {
  if (classifyServicePath(pathname) === SERVICE.ENGAGEMENT_OUTREACH) {
    return origins.engagementOutreach;
  }
  return classifyServicePath(pathname) === SERVICE.USER_MANAGEMENT ? origins.userManagement : origins.clientManagement;
}

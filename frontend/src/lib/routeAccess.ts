import { matchRoutes } from 'react-router-dom';
import type { UserRole } from '@/api/types';

// Which roles may open each role-limited page under /app. The router guards those pages with this
// table, and sign-in uses it to decide whether a saved return path suits the user who signed in.
// Pages not listed here are open to every signed-in role. The server authorizes every request again.

const agent: readonly UserRole[] = ['AGENT'];
const staff: readonly UserRole[] = ['AGENT', 'ADMIN', 'ROOT_ADMIN'];
const admin: readonly UserRole[] = ['ADMIN', 'ROOT_ADMIN'];

export const APP_ROUTE_ROLES = {
  calendar: agent,
  'cases/inbox': staff,
  'cases/new': agent,
  'cases/priority-rules': agent,
  'cases/:caseId': staff,
  clients: staff,
  'clients/transfers': admin,
  'clients/new': agent,
  'clients/:clientId': staff,
  'clients/:clientId/edit': agent,
  'clients/:clientId/accounts/new': agent,
  'accounts/:accountId': staff,
  team: admin,
  'team/invite': admin,
  'team/:userId': admin,
  lake: admin,
  'lake/reviews': admin,
  audit: admin,
  'audit/:eventId': admin,
  'import-runs': admin,
  'import-runs/:runId': admin,
  'transactions/:transactionId': staff,
  'follow-ups': agent,
  'profile/connected-apps': agent,
} as const satisfies Record<string, readonly UserRole[]>;

/** Where every role lands after sign-in; the overview renders the view for the signed-in role. */
export const HOME_PATH = '/app';

const roleLimitedRoutes = Object.entries(APP_ROUTE_ROLES).map(([path, roles]) => ({ path: `/app/${path}`, roles }));

/** False only when the path is a role-limited page the role cannot open. */
export function canOpenPath(role: UserRole, path: string): boolean {
  const pathname = path.split(/[?#]/, 1)[0];
  const match = matchRoutes(roleLimitedRoutes, pathname)?.at(-1);
  return !match || match.route.roles.includes(role);
}

/** The saved return path when the signed-in role can open it, otherwise the home page. */
export function returnPathFor(role: UserRole, returnTo: string): string {
  return canOpenPath(role, returnTo) ? returnTo : HOME_PATH;
}

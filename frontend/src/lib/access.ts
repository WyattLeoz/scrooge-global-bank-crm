import type { AccountStatus, UserResponse, UserRole } from '@/api/user-management';

// Pure authorization predicates for the staff-area UI. They mirror the backend's live policy so the
// menus, direct URLs and action controls agree. They are a convenience only: every request is
// authorized again server-side against the caller's current role, status and session.

export type InvitableRole = 'AGENT' | 'ADMIN';

export const ROLE_LABELS: Record<UserRole, string> = {
  AGENT: 'Agent',
  ADMIN: 'Administrator',
  ROOT_ADMIN: 'Root Administrator',
};

export const USER_STATUS_LABELS: Record<AccountStatus, string> = {
  PENDING: 'Pending setup',
  ACTIVE: 'Active',
  DISABLED: 'Disabled',
  DELETED: 'Deleted',
};

export function roleLabel(role: UserRole | null): string {
  return role ? (ROLE_LABELS[role] ?? role) : 'Unknown role';
}

/** The roles the signed-in administrator may invite. Root is never assignable from the application. */
export function assignableRoles(callerRole: UserRole | null): InvitableRole[] {
  if (callerRole === 'ROOT_ADMIN') return ['AGENT', 'ADMIN'];
  if (callerRole === 'ADMIN') return ['AGENT'];
  return [];
}

/** True when the caller may administer (view and manage) the target through the staff area. */
export function canAdminister(caller: UserResponse | null, target: UserResponse): boolean {
  if (!caller || caller.id === target.id) return false; // self-management uses Profile, not admin routes
  if (target.role === 'ROOT_ADMIN') return false; // Root is never created, administered or deleted here
  if (caller.role === 'ROOT_ADMIN') return target.role === 'ADMIN' || target.role === 'AGENT';
  if (caller.role === 'ADMIN') return target.role === 'AGENT';
  return false;
}

/** Root-only Agent-to-Admin promotion transition. */
export function canStartPromotion(caller: UserResponse | null, target: UserResponse): boolean {
  return caller?.role === 'ROOT_ADMIN' && target.role === 'AGENT';
}

/** Admins and Root Admin read the staff directory and the audit log. */
export function isAdministrator(role: UserRole | null): boolean {
  return role === 'ADMIN' || role === 'ROOT_ADMIN';
}

/** Agents read their assigned clients; administrators have entity-wide read-only oversight. */
export function canUseClientArea(role: UserRole | null): boolean {
  return role === 'AGENT' || isAdministrator(role);
}

/** Client business mutations remain exclusive to Agents. */
export function canWriteClients(role: UserRole | null): boolean {
  return role === 'AGENT';
}

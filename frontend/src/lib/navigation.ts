import type { UserRole } from '@/api/user-management';
import { canUseClientArea, isAdministrator } from '@/lib/access';

// The single source of truth for which sidebar sections a role may see. A section is listed only
// once its page exists and the role may use it, so navigation never advertises a section the role
// cannot use. Direct URL access is guarded separately in App.tsx with the same predicates.

export interface NavSection {
  to: string;
  label: string;
}

const CLIENTS: NavSection = { to: '/app/clients', label: 'Clients' };
const TEAM: NavSection = { to: '/app/team', label: 'Team' };
const AUDIT: NavSection = { to: '/app/audit', label: 'Audit log' };
const LAKE: NavSection = { to: '/app/lake', label: 'Ask the lake' };
const PROFILE: NavSection = { to: '/app/profile', label: 'My profile' };
const SECURITY: NavSection = { to: '/app/security', label: 'Security' };

const WORKSPACES: NavSection[] = [
  { to: '/app/cases/inbox', label: 'Client requests' },
  CLIENTS,
  { to: '/app/meetings', label: 'Meeting prep' },
  { to: '/app/outreach', label: 'Outreach queue' },
  { to: '/app/outreach/clients', label: 'Outreach clients' },
  { to: '/app/outreach/campaigns', label: 'Campaigns' },
];

const SECTIONS: Record<UserRole, NavSection[]> = {
  AGENT: [...WORKSPACES, PROFILE, SECURITY],
  ADMIN: [...WORKSPACES, TEAM, AUDIT, LAKE, PROFILE, SECURITY],
  ROOT_ADMIN: [...WORKSPACES, TEAM, AUDIT, LAKE, PROFILE, SECURITY],
};

/** Sections a role may see. An unknown or absent role gets none — it never falls back to Agent access. */
export function sectionsFor(role: UserRole | null): NavSection[] {
  if (!role) return [];
  return SECTIONS[role] ?? [];
}

/** The first section a role lands on, or null when the role has no sections yet. */
export function landingFor(role: UserRole | null): string | null {
  if (!role) return null;
  if (isAdministrator(role)) return TEAM.to;
  if (canUseClientArea(role)) return CLIENTS.to;
  return null;
}

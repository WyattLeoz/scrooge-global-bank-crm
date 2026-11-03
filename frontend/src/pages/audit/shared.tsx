import { useQuery } from '@tanstack/react-query';
import type { AuditEvent, SourceService } from '@/api/types';
import { userManagement } from '@/api/userManagement';
import { Chip } from '@/components/ui/Badge';
import { CopyId } from '@/components/ui/misc';

const serviceLabel: Record<SourceService, string> = {
  USER_MANAGEMENT: 'user-management',
  CLIENT_MANAGEMENT: 'client-management',
  ACCOUNT_MANAGEMENT: 'account-management',
  CLIENT_REQUEST_CASE_MANAGEMENT: 'case-management',
  ENGAGEMENT_OUTREACH: 'engagement-outreach',
  LAKE_EXPORTER: 'ask-the-lake',
};

export function ServiceChip({ service }: { service: SourceService }) {
  return <Chip>{serviceLabel[service]}</Chip>;
}

/** Resolves actor IDs to directory emails where the admin can see them; otherwise shows the short ID. */
export function useActorDirectory() {
  const users = useQuery({
    queryKey: ['users', 'list', 'directory-lookup'],
    queryFn: () => userManagement.listUsers(0, 100),
    staleTime: 5 * 60_000,
  });
  const map = new Map((users.data?.items ?? []).map((u) => [u.id, u.email]));
  return (actorId: string) => map.get(actorId);
}

/** Services record their own actions, such as deleting a notetaker transcript, as "system" (or "SYSTEM"). */
export const isSystemActor = (actorId: string) => actorId.toLowerCase() === 'system';

export function Actor({ actorId, lookup }: { actorId: string; lookup: (id: string) => string | undefined }) {
  if (isSystemActor(actorId)) {
    return (
      <span className="text-[13px] text-ink-secondary" title="Done by the CRM itself, not a person">
        System
      </span>
    );
  }
  const email = lookup(actorId);
  return email ? (
    <span className="text-[13px] text-ink" title={actorId}>
      {email}
    </span>
  ) : (
    <CopyId id={actorId} prefix="usr_" chip={false} />
  );
}

export function targetOf(e: AuditEvent): { kind: string; id: string; prefix: string } | null {
  if (e.accountId) return { kind: 'Account', id: e.accountId, prefix: 'acc_' };
  if (e.clientId) return { kind: 'Client', id: e.clientId, prefix: 'cli_' };
  if (e.userId) return { kind: 'User', id: e.userId, prefix: 'usr_' };
  return null;
}

import { Pill, type Tone } from '@/components/ui/Badge';
import type { AccountStatus, UserRole } from '@/api/user-management';
import { roleLabel, USER_STATUS_LABELS } from '@/lib/access';

const ROLE_TONES: Record<UserRole, Tone> = {
  ROOT_ADMIN: 'rose',
  ADMIN: 'sky',
  AGENT: 'slate',
};

const STATUS_TONES: Record<AccountStatus, Tone> = {
  ACTIVE: 'emerald',
  PENDING: 'amber',
  DISABLED: 'rose',
  DELETED: 'slate',
};

export function UserRolePill({ role }: { role: UserRole }) {
  return (
    <Pill tone={ROLE_TONES[role] ?? 'slate'} mono={false}>
      {roleLabel(role)}
    </Pill>
  );
}

export function UserStatusPill({ status }: { status: AccountStatus }) {
  return (
    <Pill tone={STATUS_TONES[status] ?? 'slate'} mono={false}>
      {USER_STATUS_LABELS[status] ?? status}
    </Pill>
  );
}

const PAGE_SIZE = 20;

/** Total pages from a flat `{ page, size, totalItems }` page, as User Management returns. */
export function totalPagesFor(totalItems: number, size = PAGE_SIZE): number {
  return Math.max(1, Math.ceil(totalItems / size));
}

export { PAGE_SIZE };

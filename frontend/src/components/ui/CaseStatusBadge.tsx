import type { CaseStatus } from '../../types';
import { Badge, type BadgeTone } from './Badge';

const statusTone: Record<CaseStatus, BadgeTone> = {
  New: 'slate',
  'In review': 'amber',
  'Needs information': 'amber',
  Escalated: 'rose',
  Approved: 'emerald',
  Rejected: 'rose',
  Completed: 'closed',
};

export function CaseStatusBadge({ status }: { status: CaseStatus }) {
  return <Badge tone={statusTone[status]}>{status}</Badge>;
}

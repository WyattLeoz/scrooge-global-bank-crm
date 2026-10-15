import type { DocumentStatus } from '../../types';
import { Badge, type BadgeTone } from './Badge';

const statusTone: Record<DocumentStatus, BadgeTone> = {
  Pending: 'slate',
  Processing: 'amber',
  Verified: 'emerald',
  'Needs replacement': 'amber',
  Rejected: 'rose',
  Failed: 'rose',
};

export function DocumentStatusBadge({ status }: { status: DocumentStatus }) {
  return <Badge tone={statusTone[status]}>{status}</Badge>;
}

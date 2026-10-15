import type { LifecycleState } from '../../lifecycleTypes';
import { Badge, type BadgeTone } from './LifecycleBadge';

const stateTone: Record<LifecycleState, BadgeTone> = {
  Active: 'emerald',
  Quiet: 'slate',
  Dormant: 'amber',
  Unreachable: 'rose',
  Closed: 'closed',
};

export function StateBadge({ state }: { state: LifecycleState }) {
  return <Badge tone={stateTone[state]}>{state}</Badge>;
}

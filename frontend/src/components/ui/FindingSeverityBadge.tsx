import type { FindingSeverity } from '../../types';
import { Badge, type BadgeTone } from './Badge';

const severityTone: Record<FindingSeverity, BadgeTone> = {
  Info: 'slate',
  Warning: 'amber',
  Critical: 'rose',
};

export function FindingSeverityBadge({ severity }: { severity: FindingSeverity }) {
  return <Badge tone={severityTone[severity]}>{severity}</Badge>;
}

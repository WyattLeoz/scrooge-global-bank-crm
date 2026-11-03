import { RotateCw } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Notice } from '@/components/ui/misc';

/** Engagement & Outreach could not be reached: the other follow-ups still show, and this says callbacks are missing. */
export function CallbacksUnavailable({ onRetry }: { onRetry: () => void }) {
  return (
    <Notice tone="amber">
      <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
        <p>Callbacks can't be loaded right now. Your other follow-ups are shown.</p>
        <Button size="sm" onClick={onRetry} icon={<RotateCw className="size-3" />}>
          Retry
        </Button>
      </div>
    </Notice>
  );
}

const MISSING: Record<'CLIENTS' | 'REMINDERS', string> = {
  CLIENTS: 'birthdays, milestone ages, years with the bank, callbacks and case check-ins',
  REMINDERS: 'birthdays, notes, promises and other client memory reasons',
};

/** Client Management could not be read for the board: what is still shown, and what is missing. */
export function SourcesUnavailable({ missing, onRetry }: { missing: ('CLIENTS' | 'REMINDERS')[]; onRetry: () => void }) {
  const what = missing.map((source) => MISSING[source]).join(', and ');
  return (
    <Notice tone="amber">
      <div className="flex flex-wrap items-center gap-x-3 gap-y-2" data-follow-ups-missing={missing.join(' ')}>
        <p>Some follow-ups can't be loaded right now ({what}). The rest are shown.</p>
        <Button size="sm" onClick={onRetry} icon={<RotateCw className="size-3" />}>
          Retry
        </Button>
      </div>
    </Notice>
  );
}

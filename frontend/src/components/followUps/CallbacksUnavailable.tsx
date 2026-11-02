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

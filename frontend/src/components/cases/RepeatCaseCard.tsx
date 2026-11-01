import { useState } from 'react';
import { Link } from 'react-router-dom';
import { GitMerge } from 'lucide-react';
import { Button } from '../ui/Button';
import { Dialog } from '../ui/Dialog';
import { STATUS_LABEL, type CaseDetail } from '../../api/clientRequests';
import { formatCaseDate } from '../../api/useCasesApi';

/**
 * The case looks like a repeat of an earlier open one for the same client. Says why, and lets the agent merge it there or
 * say it is not a repeat. Nothing merges until they confirm.
 */
export function RepeatCaseCard({
  detail,
  busy,
  onMerge,
  onNotARepeat,
}: {
  detail: CaseDetail;
  busy: boolean;
  onMerge: (into: string) => Promise<boolean>;
  onNotARepeat: (of: string) => void;
}) {
  const [confirming, setConfirming] = useState(false);
  const original = detail.repeatOf;
  if (!original) return null;
  const repeat = detail.requestCase.caseNumber;
  return (
    <section role="note" aria-labelledby="repeat-case" className="rounded-lg border border-amber-200 bg-amber-50 p-4">
      <div className="flex items-start gap-3">
        <GitMerge size={16} className="mt-0.5 shrink-0 text-amber-800" aria-hidden />
        <div className="min-w-0 flex-1">
          <h2 id="repeat-case" className="text-sm font-semibold text-amber-950">
            Looks like a repeat of{' '}
            <Link to={`/app/cases/${encodeURIComponent(original.caseNumber)}`} className="font-mono hover:underline">
              {original.caseNumber}
            </Link>
          </h2>
          <p className="mt-0.5 text-xs text-amber-900">
            {original.subject ? `“${original.subject}” · ` : ''}
            {STATUS_LABEL[original.status]} · opened {formatCaseDate(original.createdAt)}
          </p>
          <ul className="mt-2 grid gap-0.5 text-xs text-amber-950">
            {original.reasons.map((reason) => (
              <li key={reason}>· {reason}</li>
            ))}
          </ul>
          <div className="mt-3 flex flex-wrap gap-2">
            <Button size="sm" variant="primary" disabled={busy} onClick={() => setConfirming(true)}>
              Merge into {original.caseNumber}
            </Button>
            <Button size="sm" variant="secondary" disabled={busy} onClick={() => onNotARepeat(original.caseNumber)}>
              Not a repeat
            </Button>
          </div>
        </div>
      </div>
      <Dialog
        open={confirming}
        onClose={() => setConfirming(false)}
        title={`Merge ${repeat} into ${original.caseNumber}?`}
        description="This cannot be undone."
        footer={
          <>
            <Button variant="ghost" onClick={() => setConfirming(false)}>
              Cancel
            </Button>
            <Button
              variant="primary"
              loading={busy}
              disabled={busy}
              onClick={async () => {
                if (await onMerge(original.caseNumber)) setConfirming(false);
              }}
            >
              Merge
            </Button>
          </>
        }
      >
        <ul className="grid list-disc gap-1.5 pl-4 text-[13px] text-slate-700">
          <li>
            Its emails, attachments and meeting notes move to {original.caseNumber}
            {detail.requestCase.source === 'GMAIL' ? ", and the client's next email in this thread goes there too." : '.'}
          </li>
          <li>Anything already received on its checklist counts on {original.caseNumber}'s checklist.</li>
          <li>
            {repeat} closes as Rejected, with “Merged into {original.caseNumber}” on both timelines.
          </li>
        </ul>
      </Dialog>
    </section>
  );
}

/** A case merged into another: point there, since its emails and attachments moved. */
export function MergedNote({ into }: { into: string }) {
  return (
    <p role="note" className="rounded-lg border border-line bg-slate-50 px-4 py-3 text-sm text-slate-700">
      <GitMerge size={14} className="mr-1.5 inline align-[-2px] text-slate-500" aria-hidden />
      Merged into{' '}
      <Link to={`/app/cases/${encodeURIComponent(into)}`} className="font-mono font-medium text-ink hover:underline">
        {into}
      </Link>{' '}
      as a repeat. Its emails, attachments and meeting notes are there now.
    </p>
  );
}

import { CheckCircle2, CircleHelp, XCircle } from 'lucide-react';
import type { CheckOutcome, CheckedDocument } from '../../api/clientRequests';

const ICON = { PASS: CheckCircle2, FAIL: XCircle, UNKNOWN: CircleHelp } as const;
const TONE: Record<CheckOutcome, string> = { PASS: 'text-emerald-600', FAIL: 'text-rose-600', UNKNOWN: 'text-amber-600' };
const SAID: Record<CheckOutcome, string> = { PASS: 'Passed', FAIL: 'Failed', UNKNOWN: "Can't tell" };

/** In plain words, how the checks came out: "3 of 4 checks passed, 1 failed". */
export function checksSummary(document: CheckedDocument) {
  const count = (o: CheckOutcome) => document.checks.filter((c) => c.outcome === o).length;
  const parts = [`${count('PASS')} of ${document.checks.length} checks passed`];
  if (count('FAIL')) parts.push(`${count('FAIL')} failed`);
  if (count('UNKNOWN')) parts.push(`${count('UNKNOWN')} can't tell`);
  return parts.join(', ');
}

/**
 * One document's checks against a checklist item, each with its evidence. The agent decides; these rules say what
 * the document shows, not whether it is genuine.
 */
export function DocumentChecksList({ document }: { document: CheckedDocument }) {
  return (
    <div className="mt-2 rounded-md border border-line bg-slate-50/60 p-3">
      <div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-0.5">
        <div className="text-xs font-medium text-ink">
          {document.filename} <span className="font-normal text-slate-500">· {document.kindLabel}</span>
        </div>
        <div className="text-[11px] text-slate-500">{checksSummary(document)}</div>
      </div>
      <ul className="mt-2 space-y-1.5">
        {document.checks.map((check) => {
          const Icon = ICON[check.outcome];
          return (
            <li key={check.rule} className="flex items-start gap-2 text-xs">
              <Icon size={14} className={`mt-px shrink-0 ${TONE[check.outcome]}`} aria-label={SAID[check.outcome]} />
              <div className="min-w-0">
                <span className="font-medium text-ink">{check.label}</span>
                <span className="text-slate-600"> · {check.evidence}</span>
              </div>
            </li>
          );
        })}
      </ul>
      <p className="mt-2 text-[10px] text-slate-400">
        Read by AI and checked by fixed rules. This shows what the document says, not that it is genuine: open the file before relying on
        it.
      </p>
    </div>
  );
}

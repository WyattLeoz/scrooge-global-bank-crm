import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Card } from '../ui/Card';
import { Badge } from '../ui/Badge';
import { STATUS_LABEL, type RequestCategory, type RequirementStatus, type SimilarCase, type SimilarCases } from '../../api/clientRequests';
import { useCasesApi } from '../../api/useCasesApi';
import { checklistHints, similarSummary, tookLabel } from '../../lib/similarCases';

const MARK: Record<Exclude<RequirementStatus, 'PENDING'>, string> = { RECEIVED: '✓', NOT_APPLICABLE: 'n/a' };

/** "Statement ✓ · Card status n/a"; items left pending, as on a rejected case, are left out. */
const settled = (checklist: SimilarCase['checklist']) =>
  checklist.flatMap((item) => (item.status === 'PENDING' ? [] : [`${item.label} ${MARK[item.status]}`])).join(' · ');

const closedOn = (iso: string) => new Date(iso).toLocaleDateString('en-SG', { day: 'numeric', month: 'short', timeZone: 'Asia/Singapore' });

/**
 * How the agent's own closed cases like this one ended: outcomes, time taken, which checklist items were needed, and the
 * closest few to open. Fixed fields only; it never shows another case's emails or notes.
 */
export function SimilarCasesCard({ caseNumber, category }: { caseNumber: string; category: RequestCategory }) {
  const api = useCasesApi();
  const [similar, setSimilar] = useState<SimilarCases | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let current = true;
    setSimilar(null);
    setFailed(false);
    api
      .similar(caseNumber)
      .then((found) => current && setSimilar(found))
      .catch(() => current && setFailed(true));
    return () => {
      current = false;
    };
  }, [api, caseNumber]);

  const hints = similar ? checklistHints(similar) : [];
  return (
    <Card className="p-5">
      <h2 className="text-sm font-semibold text-ink">How your similar cases ended</h2>
      {!similar && !failed && <p className="mt-2 text-xs text-slate-500">Looking through your closed cases…</p>}
      {failed && <p className="mt-2 text-xs text-slate-500">Your closed cases could not be read just now.</p>}
      {similar && (
        <>
          <p className="mt-1 text-sm text-slate-700">{similarSummary(similar, category)}</p>
          {hints.length > 0 && (
            <ul className="mt-2 grid gap-0.5 text-xs text-slate-600" aria-label="Checklist on completed cases">
              {hints.map((hint) => (
                <li key={hint}>{hint}</li>
              ))}
            </ul>
          )}
          {similar.closest.length > 0 && (
            <ul className="mt-3 divide-y divide-line border-t border-line" aria-label="Closest closed cases">
              {similar.closest.map((s) => (
                <li key={s.caseNumber} className="py-2.5">
                  <div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-[13px]">
                    <Link to={`/app/cases/${encodeURIComponent(s.caseNumber)}`} className="font-mono font-medium text-ink hover:underline">
                      {s.caseNumber}
                    </Link>
                    <Badge tone={s.outcome === 'COMPLETED' ? 'emerald' : 'rose'}>{STATUS_LABEL[s.outcome]}</Badge>
                    <span className="text-xs text-slate-500">
                      in {tookLabel(s.hoursTaken)} · closed {closedOn(s.closedAt)}
                    </span>
                  </div>
                  {settled(s.checklist) && <p className="mt-1 text-xs text-slate-600">{settled(s.checklist)}</p>}
                  {s.inCommon.length > 0 && (
                    <div className="mt-1 flex flex-wrap gap-1">
                      {s.inCommon.map((reason) => (
                        <span key={reason} className="rounded bg-slate-100 px-1.5 py-0.5 text-[11px] text-ink-secondary">
                          {reason}
                        </span>
                      ))}
                    </div>
                  )}
                </li>
              ))}
            </ul>
          )}
        </>
      )}
    </Card>
  );
}

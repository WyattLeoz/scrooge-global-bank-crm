import { Link } from 'react-router-dom';
import { CATEGORY_LABEL, STATUS_LABEL, type OpenClientCase } from '@/api/clientRequests';
import { deadlineLabel } from '@/lib/caseDeadline';

/**
 * The client is waiting on a fix: say so before the Agent reaches out, so the conversation starts with the case and no
 * one pitches a product to an unhappy client.
 */
export function OpenCasesWarning({ cases }: { cases: OpenClientCase[] }) {
  if (!cases.length) return null;
  return (
    <section role="note" aria-labelledby="follow-up-open-cases" className="rounded-lg border border-amber-200 bg-amber-50 p-3">
      <h3 id="follow-up-open-cases" className="text-[13px] font-semibold text-amber-900">
        {cases.length === 1 ? 'This client has an open case' : `This client has ${cases.length} open cases`}
      </h3>
      <p className="mt-0.5 text-xs text-amber-900">Start with how it's going, and hold off on new products until it's fixed.</p>
      <ul className="mt-2 grid gap-1">
        {cases.map((c) => {
          const due = deadlineLabel(c);
          return (
            <li key={c.caseNumber} className="text-xs text-amber-950">
              <Link to={`/app/cases/${c.caseNumber}`} className="font-mono font-medium hover:underline">
                {c.caseNumber}
              </Link>{' '}
              · {CATEGORY_LABEL[c.category]} · {STATUS_LABEL[c.status]}
              {due && <span className={due.tone === 'slate' ? '' : 'font-semibold'}> · {due.text}</span>}
            </li>
          );
        })}
      </ul>
    </section>
  );
}

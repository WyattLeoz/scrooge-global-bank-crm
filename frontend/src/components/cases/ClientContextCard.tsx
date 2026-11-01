import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { AlertTriangle, RefreshCw } from 'lucide-react';
import { Card, DataRow } from '../ui/Card';
import { Button } from '../ui/Button';
import { Badge } from '../ui/Badge';
import { Notice } from '../ui/misc';
import { useSpinToRest } from '../ui/useSpinToRest';
import { ApiError } from '../../api/http';
import { CATEGORY_LABEL, STATUS_LABEL, type CaseClientContext } from '../../api/clientRequests';
import { formatCaseDate, useCasesApi } from '../../api/useCasesApi';

const money = (amount: number) => `S$${amount.toLocaleString('en-SG', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;

const STATUS_TONE: Record<string, 'emerald' | 'amber' | 'rose' | 'slate'> = {
  COMPLETED: 'emerald',
  PENDING: 'amber',
  FAILED: 'rose',
};

/**
 * The client beside the case: profile, accounts, recent transactions and their earlier cases, read
 * live from Client Management. Findings come from fixed rules over the records, not a model.
 */
export function ClientContextCard({ caseNumber }: { caseNumber: string }) {
  const api = useCasesApi();
  const [context, setContext] = useState<CaseClientContext | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const refreshSpin = useSpinToRest(loading);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setContext(await api.clientContext(caseNumber));
    } catch (e) {
      setError(e instanceof ApiError ? (e.detail ?? e.title ?? 'Could not load the client') : 'Could not load the client');
    } finally {
      setLoading(false);
    }
  }, [api, caseNumber]);

  useEffect(() => {
    void load();
  }, [load]);

  return (
    <Card className="p-5">
      <div className="flex items-baseline justify-between gap-2">
        <h2 className="text-sm font-semibold text-ink">Client</h2>
        <Button size="sm" variant="ghost" onClick={() => void load()} disabled={loading} aria-label="Refresh client records">
          <RefreshCw size={13} {...refreshSpin} />
        </Button>
      </div>

      {loading && !context && <p className="mt-2 text-xs text-slate-500">Loading the client's records…</p>}
      {error && (
        <div className="mt-3">
          <Notice tone="rose">{error}</Notice>
        </div>
      )}

      {context && context.status !== 'AVAILABLE' && (
        <div className="mt-3">
          <Notice tone={context.status === 'UNAVAILABLE' ? 'rose' : 'slate'}>{context.message}</Notice>
        </div>
      )}

      {context?.client && (
        <dl className="mt-3 divide-y divide-line">
          <DataRow label="Name">{[context.client.firstName, context.client.lastName].filter(Boolean).join(' ')}</DataRow>
          {context.client.phoneNumber && <DataRow label="Phone">{context.client.phoneNumber}</DataRow>}
          {context.client.address && (
            // Its own row: the shared one truncates, and an address change needs the whole address on file.
            <div className="flex justify-between gap-4 py-1.5 text-[13px]">
              <dt className="shrink-0 text-ink-secondary">Address</dt>
              <dd className="text-right font-medium text-ink">
                {context.client.address}
                {context.client.postalCode ? `, Singapore ${context.client.postalCode}` : ''}
              </dd>
            </div>
          )}
          <DataRow label="Verification">
            <Badge tone={context.client.verificationStatus === 'APPROVED' ? 'emerald' : 'amber'}>
              {context.client.verificationStatus === 'APPROVED' ? 'Verified' : 'Not verified'}
            </Badge>
          </DataRow>
          {context.accounts.length > 0 && (
            <DataRow label="Accounts">
              {context.accounts.map((a) => `${a.accountType} (${a.accountStatus.toLowerCase()})`).join(', ')}
            </DataRow>
          )}
        </dl>
      )}

      {context && context.observations.length > 0 && (
        <div className="mt-4 space-y-1.5">
          <h3 className="text-xs font-semibold text-ink">Found in their transactions</h3>
          <ul className="space-y-1.5">
            {context.observations.map((o) => (
              <li
                key={`${o.kind}-${o.summary}`}
                className="flex items-start gap-2 rounded-md bg-amber-50 px-2.5 py-1.5 text-xs text-amber-900"
              >
                <AlertTriangle size={13} className="mt-0.5 shrink-0" aria-hidden />
                {o.summary}
              </li>
            ))}
          </ul>
        </div>
      )}

      {context && context.transactions.length > 0 && (
        <div className="mt-4">
          <h3 className="text-xs font-semibold text-ink">
            Recent transactions <span className="font-normal text-slate-500">(last 90 days, highlighted ones match the findings)</span>
          </h3>
          <div className="mt-2 overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="text-slate-500">
                <tr>
                  <th className="py-1 pr-3 font-medium">When</th>
                  <th className="hidden py-1 pr-3 font-medium sm:table-cell">Account</th>
                  <th className="py-1 pr-3 text-right font-medium">Amount</th>
                  <th className="py-1 font-medium">Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-line">
                {context.transactions.map((t) => (
                  <tr key={t.transactionId} className={t.highlighted ? 'bg-amber-50' : undefined}>
                    <td className="whitespace-nowrap py-1.5 pr-3 text-slate-700">{formatCaseDate(t.occurredAt)}</td>
                    <td className="hidden py-1.5 pr-3 text-slate-600 sm:table-cell">{t.accountType ?? '—'}</td>
                    <td
                      className={`tnum whitespace-nowrap py-1.5 pr-3 text-right ${t.type === 'DEPOSIT' ? 'text-emerald-700' : 'text-ink'}`}
                    >
                      {t.type === 'DEPOSIT' ? '+' : '−'}
                      {money(t.amount)}
                    </td>
                    <td className="py-1.5">
                      <Badge tone={STATUS_TONE[t.status] ?? 'slate'} dot={false}>
                        {t.status.toLowerCase()}
                      </Badge>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {context.moreTransactions && (
            <p className="mt-1 text-[11px] text-slate-400">Showing the recent ones; open the client's profile for full history.</p>
          )}
        </div>
      )}

      {context && (
        <div className="mt-4">
          <h3 className="text-xs font-semibold text-ink">Earlier cases</h3>
          {context.pastCases.length === 0 ? (
            <p className="mt-1 text-xs text-slate-500">None for this client.</p>
          ) : (
            <ul className="mt-1 space-y-1">
              {context.pastCases.map((p) => (
                <li key={p.caseNumber} className="flex flex-wrap items-baseline gap-x-2 text-xs">
                  <Link to={`/app/cases/${encodeURIComponent(p.caseNumber)}`} className="font-mono text-ink hover:underline">
                    {p.caseNumber}
                  </Link>
                  <span className="text-slate-600">{CATEGORY_LABEL[p.category]}</span>
                  <span className="text-slate-400">
                    {STATUS_LABEL[p.status]} · {formatCaseDate(p.createdAt)}
                  </span>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </Card>
  );
}

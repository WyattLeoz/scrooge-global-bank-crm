import { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import clsx from 'clsx';
import { CasePageFrame } from '../components/layout/AppShell';
import { Eyebrow } from '../components/ui/Eyebrow';
import { MetricCard } from '../components/ui/MetricCard';
import { Badge } from '../components/ui/Badge';
import { CaseStatusBadge } from '../components/ui/CaseStatusBadge';
import { TableContainer, THead, Th, Tr, Td } from '../components/ui/Table';
import { Button, ButtonLink } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { useStore, formatDate, DEMO_NOW } from '../api';
import type { CaseStatus, RequestCase, RequestCategory } from '../types';

type StatusFilter = 'All' | CaseStatus;
type CategoryFilter = 'All' | RequestCategory;

const STATUSES: StatusFilter[] = ['All', 'New', 'In review', 'Needs information', 'Escalated', 'Approved', 'Rejected', 'Completed'];
const CATEGORIES: CategoryFilter[] = [
  'All',
  'Client onboarding',
  'Personal details change',
  'Account application',
  'Transaction dispute',
  'General enquiry',
];

function flaggedCount(requestCase: RequestCase) {
  return requestCase.documents
    .filter((document) => !document.supersededBy)
    .flatMap((document) => document.findings)
    .filter((finding) => finding.severity === 'Warning' || finding.severity === 'Critical').length;
}

export function CaseInboxPage() {
  const { cases, currentAgent } = useStore();
  const myCases = useMemo(() => cases.filter((requestCase) => requestCase.assignedAgent === currentAgent.id), [cases, currentAgent.id]);
  const [status, setStatus] = useState<StatusFilter>('All');
  const [category, setCategory] = useState<CategoryFilter>('All');
  const [search, setSearch] = useState('');
  const [flaggedOnly, setFlaggedOnly] = useState(false);

  const visible = useMemo(
    () =>
      [...myCases]
        .filter((c) => status === 'All' || c.status === status)
        .filter((c) => category === 'All' || c.category === category)
        .filter((c) => !flaggedOnly || flaggedCount(c) > 0)
        .filter((c) => {
          const q = search.trim().toLowerCase();
          if (!q) return true;
          return (
            c.id.toLowerCase().includes(q) ||
            c.clientName.toLowerCase().includes(q) ||
            c.clientRef.toLowerCase().includes(q) ||
            c.externalRequestId.toLowerCase().includes(q)
          );
        })
        .sort((a, b) => new Date(b.updatedAt).getTime() - new Date(a.updatedAt).getTime()),
    [myCases, status, category, search, flaggedOnly],
  );

  const openCount = myCases.filter((c) => !['Completed', 'Rejected'].includes(c.status)).length;
  const needsInfoCount = myCases.filter((c) => c.status === 'Needs information').length;
  const escalatedCount = myCases.filter((c) => c.status === 'Escalated').length;
  const flaggedCasesCount = myCases.filter((c) => flaggedCount(c) > 0).length;
  const completedCount = myCases.filter((c) => c.status === 'Completed').length;
  const specialistHandoffs = myCases.filter((c) => c.specialistUpdatePending || c.specialistReviewStatus === 'Returned to agent');

  return (
    <CasePageFrame breadcrumb="Client requests / Inbox preview">
      <Eyebrow>{formatDate(DEMO_NOW)} · Client Request Management</Eyebrow>
      <h1 className="mt-1 text-2xl font-semibold tracking-[-0.035em] text-ink">Request inbox</h1>
      <p className="mt-1 text-sm text-slate-500">Explore request review, evidence decisions and specialist handover using sample cases.</p>

      <div className="mt-4">
        <ButtonLink to="/app/cases">Open NRIC analysis</ButtonLink>
      </div>
      <div className="mt-4 rounded-lg border border-slate-200 bg-white p-4">
        <div className="text-xs font-medium text-slate-500">Suggested demo cases</div>
        <div className="mt-2 grid gap-2 sm:grid-cols-2">
          <Link
            to="/app/cases/CASE-2026-1002"
            className="rounded-lg border border-slate-200 p-3 hover:border-amber-300 hover:bg-amber-50/50"
          >
            <div className="text-sm font-semibold text-slate-900">
              Address mismatch <span className="font-mono text-xs text-slate-400">· 1002</span>
            </div>
            <div className="mt-1 text-xs text-slate-500">Compare the requested address with the submitted proof.</div>
          </Link>
          <Link to="/app/cases/CASE-2026-1004" className="rounded-lg border border-slate-200 p-3 hover:border-rose-300 hover:bg-rose-50/50">
            <div className="text-sm font-semibold text-slate-900">
              Possible document alteration <span className="font-mono text-xs text-slate-400">· 1004</span>
            </div>
            <div className="mt-1 text-xs text-slate-500">Inspect the flagged amount on a transaction dispute.</div>
          </Link>
        </div>
      </div>

      <div className="mt-6 grid grid-cols-2 lg:grid-cols-6 gap-4">
        <MetricCard label="Open cases" value={String(openCount)} />
        <MetricCard label="Needs information" value={String(needsInfoCount)} />
        <MetricCard label="Escalated" value={String(escalatedCount)} />
        <MetricCard label="Flagged cases" value={String(flaggedCasesCount)} />
        <MetricCard label="Specialist updates" value={String(specialistHandoffs.length)} />
        <MetricCard label="Completed" value={String(completedCount)} />
      </div>

      {specialistHandoffs.length > 0 && (
        <Card className="mt-4 border-indigo-200 bg-indigo-50/60 p-4">
          <div className="text-sm font-semibold text-indigo-950">Specialist updates for your cases</div>
          <p className="mt-1 text-xs text-indigo-800">A specialist added a note or returned an assessment for these cases.</p>
          <div className="mt-3 flex flex-wrap gap-2">
            {specialistHandoffs.map((requestCase) => (
              <Link
                key={requestCase.id}
                to={`/app/cases/${requestCase.id}`}
                className="inline-flex items-center gap-2 rounded-lg border border-indigo-200 bg-white px-3 py-2 text-xs font-medium text-indigo-900 hover:bg-indigo-50"
              >
                <span>{requestCase.id}</span>
                <Badge tone="amber">{requestCase.specialistReviewDisposition ?? 'New note'}</Badge>
              </Link>
            ))}
          </div>
        </Card>
      )}

      <div className="mt-6 flex flex-wrap items-center gap-3">
        <input
          type="text"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Search by case, client or external request ID"
          className="h-8 w-72 rounded-lg border border-slate-200 px-3 text-xs placeholder:text-slate-400 focus:outline-none focus:ring-1 focus:ring-slate-900"
        />
        <select
          value={category}
          onChange={(e) => setCategory(e.target.value as CategoryFilter)}
          className="h-8 rounded-lg border border-slate-200 px-2.5 text-xs text-slate-600 focus:outline-none focus:ring-1 focus:ring-slate-900"
        >
          {CATEGORIES.map((c) => (
            <option key={c} value={c}>
              {c === 'All' ? 'All categories' : c}
            </option>
          ))}
        </select>
      </div>

      <div className="mt-3 flex flex-wrap gap-2">
        <button
          type="button"
          onClick={() => setFlaggedOnly((value) => !value)}
          aria-pressed={flaggedOnly}
          className={clsx(
            'h-8 px-3 rounded-lg text-sm font-medium border transition-colors',
            flaggedOnly ? 'bg-rose-700 text-white border-transparent' : 'bg-white text-rose-700 border-rose-200 hover:bg-rose-50',
          )}
        >
          Flagged ({flaggedCasesCount})
        </button>
        {STATUSES.map((s) => (
          <button
            key={s}
            type="button"
            onClick={() => setStatus(s)}
            className={clsx(
              'h-8 px-3 rounded-lg text-sm font-medium border transition-colors',
              status === s ? 'bg-brand text-white border-transparent' : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-50',
            )}
          >
            {s}
          </button>
        ))}
      </div>

      <div className="mt-4">
        <TableContainer>
          <table className="w-full min-w-[980px] border-collapse">
            <THead>
              <tr>
                <Th>Case</Th>
                <Th>Client</Th>
                <Th>Category</Th>
                <Th>Status</Th>
                <Th>Flags</Th>
                <Th>Missing items</Th>
                <Th>Updated</Th>
                <Th className="text-right">Action</Th>
              </tr>
            </THead>
            <tbody>
              {visible.map((c) => (
                <Tr key={c.id}>
                  <Td>
                    <Link to={`/app/cases/${c.id}`} className="text-sm font-medium text-ink hover:underline">
                      {c.id}
                    </Link>
                    <div className="text-xs font-mono tnum text-slate-400">{c.externalRequestId}</div>
                  </Td>
                  <Td>
                    <div className="text-sm text-ink">{c.clientName}</div>
                    <div className="text-xs font-mono tnum text-slate-400">{c.clientRef}</div>
                  </Td>
                  <Td className="text-sm text-slate-600">{c.category}</Td>
                  <Td>
                    <CaseStatusBadge status={c.status} />
                  </Td>
                  <Td>
                    {flaggedCount(c) > 0 ? (
                      <Badge tone="rose">{flaggedCount(c)} findings</Badge>
                    ) : (
                      <span className="text-sm text-slate-400">—</span>
                    )}
                  </Td>
                  <Td className="text-sm text-slate-600">
                    {c.missingItems.length > 0 ? c.missingItems.join(', ') : <span className="text-slate-400">—</span>}
                  </Td>
                  <Td className="text-xs font-mono tnum text-slate-500">{formatDate(c.updatedAt)}</Td>
                  <Td className="text-right">
                    <Link to={`/app/cases/${c.id}`}>
                      <Button size="sm" variant="secondary">
                        Open
                      </Button>
                    </Link>
                  </Td>
                </Tr>
              ))}
              {visible.length === 0 && (
                <tr>
                  <td colSpan={8} className="py-10 text-center text-sm text-slate-400">
                    No cases match the current filters.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </TableContainer>
      </div>
    </CasePageFrame>
  );
}

import { Fragment, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { ArrowUp, ArrowDown, ChevronDown, ChevronRight } from 'lucide-react';
import { LifecyclePageFrame as AppShell } from '../components/layout/LifecyclePageFrame';
import { RecordInteraction } from '../components/RecordInteraction';
import { MetricCard } from '../components/ui/MetricCard';
import { Eyebrow } from '../components/ui/LifecycleEyebrow';
import { Badge } from '../components/ui/LifecycleBadge';
import { StateBadge } from '../components/ui/StateBadge';
import { ScorePill } from '../components/ui/ScorePill';
import { Button } from '../components/ui/LifecycleButton';
import { TableContainer, THead, Th, Tr, Td } from '../components/ui/LifecycleTable';
import { useStore, formatDate, DEMO_NOW } from '../api/lifecycle';
import type { QueueItem, QueueItemKind } from '../lifecycleTypes';
import clsx from 'clsx';

const AGENT_ID = 'agent-7';

type Filter = 'All' | 'Callbacks' | 'Campaign' | 'Lifecycle';

const LIFECYCLE_KINDS: QueueItemKind[] = ['Reactivation', 'Check-in', 'Birthday', 'Anniversary'];

function matchesFilter(item: QueueItem, filter: Filter): boolean {
  if (filter === 'All') return true;
  if (filter === 'Callbacks') return item.kind === 'Callback';
  if (filter === 'Campaign') return item.kind === 'Campaign call';
  return LIFECYCLE_KINDS.includes(item.kind);
}

export function QueuePage() {
  const { getQueue, getClient, interactions, clients, readOnly } = useStore();
  const [filter, setFilter] = useState<Filter>('All');
  const [recordFor, setRecordFor] = useState<{ clientId: string; campaignId?: string } | null>(null);
  const [expanded, setExpanded] = useState<string | null>('q-CLI-SG-92841');

  const queue = useMemo(
    () => (readOnly ? [...new Set(clients.map((c) => c.assignedAgentId))].flatMap((id) => getQueue(id)) : getQueue(AGENT_ID)),
    [getQueue, clients, readOnly],
  );
  const visible = queue.filter((i) => matchesFilter(i, filter));

  const callbacksDueToday = queue.filter((i) => i.kind === 'Callback' && i.dueAt?.slice(0, 10) === DEMO_NOW.slice(0, 10)).length;
  const scored = queue.filter((i) => i.score);
  const avgScore = scored.length ? Math.round((scored.reduce((sum, i) => sum + (i.score?.probability ?? 0), 0) / scored.length) * 100) : 0;
  const weekAgo = new Date(DEMO_NOW).getTime() - 7 * 24 * 60 * 60 * 1000;
  const convertedThisWeek = interactions.filter(
    (i) =>
      i.outcome === 'Converted' &&
      new Date(i.timestamp).getTime() >= weekAgo &&
      new Date(i.timestamp).getTime() <= new Date(DEMO_NOW).getTime() + 24 * 3600000,
  ).length;

  return (
    <AppShell breadcrumb="Outreach / Queue">
      <Eyebrow>{`${formatDate(DEMO_NOW)} · Fictional demo data`}</Eyebrow>
      <h1 className="mt-1 text-2xl font-semibold tracking-[-0.035em] text-ink">Outreach queue</h1>

      <div className="mt-6 grid grid-cols-2 lg:grid-cols-4 gap-4">
        <MetricCard label="Items in queue" value={String(queue.length)} />
        <MetricCard label="Callbacks due today" value={String(callbacksDueToday)} />
        <MetricCard label="Avg demo conversion score" value={`${avgScore}%`} />
        <MetricCard label="Converted this week" value={String(convertedThisWeek)} />
      </div>

      <div className="mt-6 flex gap-2">
        {(['All', 'Callbacks', 'Campaign', 'Lifecycle'] as Filter[]).map((f) => (
          <button
            key={f}
            type="button"
            onClick={() => setFilter(f)}
            className={clsx(
              'h-8 px-3 rounded-lg text-sm font-medium border transition-colors',
              filter === f ? 'bg-brand text-white border-transparent' : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-50',
            )}
          >
            {f}
          </button>
        ))}
      </div>

      <div className="mt-4">
        <TableContainer>
          <table className="w-full min-w-[980px] border-collapse">
            <THead>
              <tr>
                <Th className="w-12">Rank</Th>
                <Th>Client</Th>
                <Th>Type</Th>
                <Th>Why in queue</Th>
                <Th>Score</Th>
                <Th>State</Th>
                <Th className="text-right">Action</Th>
              </tr>
            </THead>
            <tbody>
              {visible.map((item, idx) => {
                const client = getClient(item.clientId);
                if (!client) return null;
                const isExpanded = expanded === item.id;
                return (
                  <Fragment key={item.id}>
                    <Tr className={item.overdue ? 'bg-rose-50/40' : undefined}>
                      <Td className="font-mono tnum text-sm text-slate-500">#{idx + 1}</Td>
                      <Td>
                        <Link to={`/app/outreach/clients/${client.id}`} className="text-sm font-medium text-ink hover:underline">
                          {client.name}
                        </Link>
                        <div className="text-xs font-mono tnum text-slate-400">{client.id}</div>
                      </Td>
                      <Td className="text-sm text-slate-600">{item.kind}</Td>
                      <Td>
                        <div className="flex items-center gap-2">
                          {item.overdue && <Badge tone="rose">Overdue</Badge>}
                          <button
                            type="button"
                            onClick={() => setExpanded(isExpanded ? null : item.id)}
                            aria-expanded={item.score ? isExpanded : undefined}
                            aria-label={`Model explanation for ${client.name}`}
                            className="text-sm text-slate-600 hover:text-ink text-left"
                          >
                            {item.score ? (
                              isExpanded ? (
                                <ChevronDown size={14} className="inline mr-1" />
                              ) : (
                                <ChevronRight size={14} className="inline mr-1" />
                              )
                            ) : null}
                            {item.whyInQueue}
                          </button>
                        </div>
                      </Td>
                      <Td>
                        {item.score ? (
                          <ScorePill probability={item.score.probability} estimated={item.score.estimated} />
                        ) : (
                          <span className="text-sm text-slate-400">—</span>
                        )}
                      </Td>
                      <Td>
                        <StateBadge state={client.state} />
                      </Td>
                      <Td className="text-right">
                        {!readOnly && (
                          <Button
                            size="sm"
                            variant="secondary"
                            onClick={() => setRecordFor({ clientId: client.id, campaignId: item.campaignId })}
                          >
                            Record
                          </Button>
                        )}
                      </Td>
                    </Tr>
                    {isExpanded && item.score && (
                      <tr className="border-b border-slate-100 bg-slate-50/50">
                        <td />
                        <td colSpan={6} className="px-4 py-3">
                          <div className="text-[11px] uppercase tracking-wider text-slate-500 mb-2">
                            Illustrative model explanation · demo score
                          </div>
                          <div className="flex flex-wrap gap-2">
                            {item.score.reasons.map((r, i) => (
                              <span
                                key={i}
                                className={clsx(
                                  'inline-flex items-center gap-1 rounded-full border px-2.5 py-1 text-xs',
                                  r.direction === 'up'
                                    ? 'bg-[#ECFDF5] text-[#047857] border-[#A7F3D0]'
                                    : 'bg-[#FFF1F2] text-[#E11D48] border-[#FECDD3]',
                                )}
                              >
                                {r.direction === 'up' ? <ArrowUp size={11} /> : <ArrowDown size={11} />}
                                {r.text}
                              </span>
                            ))}
                          </div>
                        </td>
                      </tr>
                    )}
                  </Fragment>
                );
              })}
              {visible.length === 0 && (
                <tr>
                  <td colSpan={7} className="px-4 py-10 text-center text-sm text-slate-500">
                    No actionable items in this filter.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </TableContainer>
      </div>

      {!readOnly && recordFor && (
        <RecordInteraction clientId={recordFor.clientId} campaignId={recordFor.campaignId} onClose={() => setRecordFor(null)} />
      )}
    </AppShell>
  );
}

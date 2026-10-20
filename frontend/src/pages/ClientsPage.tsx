import { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { LifecyclePageFrame as AppShell } from '../components/layout/LifecyclePageFrame';
import { Eyebrow } from '../components/ui/LifecycleEyebrow';
import { StateBadge } from '../components/ui/StateBadge';
import { TableContainer, THead, Th, Tr, Td } from '../components/ui/LifecycleTable';
import { useStore, formatDate } from '../api/lifecycle';
import type { LifecycleState } from '../lifecycleTypes';

const AGENT_ID = 'agent-7';
const FILTERS: (LifecycleState | 'All')[] = ['All', 'Active', 'Quiet', 'Dormant', 'Unreachable', 'Closed'];

export function ClientsPage() {
  const { clients, readOnly } = useStore();
  const [filter, setFilter] = useState<LifecycleState | 'All'>('All');
  const [search, setSearch] = useState('');

  const mine = useMemo(() => (readOnly ? clients : clients.filter((c) => c.assignedAgentId === AGENT_ID)), [clients, readOnly]);
  const visible = mine.filter(
    (c) =>
      (filter === 'All' || c.state === filter) &&
      (search.trim() === '' ||
        c.name.toLowerCase().includes(search.trim().toLowerCase()) ||
        c.id.toLowerCase().includes(search.trim().toLowerCase())),
  );

  return (
    <AppShell breadcrumb="Clients > Registry">
      <Eyebrow>
        {mine.length} {readOnly ? 'preview clients across Agents' : 'clients assigned to you'}
      </Eyebrow>
      <h1 className="mt-1 text-2xl font-semibold tracking-[-0.035em] text-ink">Clients</h1>

      <div className="mt-6 flex flex-wrap items-center gap-3">
        <input
          type="text"
          placeholder="Search by name or client ID"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          className="h-9 w-64 max-w-full rounded-lg border border-slate-200 px-3 text-xs placeholder:text-slate-400 focus:outline-none focus:ring-1 focus:ring-slate-900"
        />
        <div className="flex gap-2">
          {FILTERS.map((f) => (
            <button
              key={f}
              type="button"
              onClick={() => setFilter(f)}
              className={
                'h-8 px-3 rounded-lg text-sm font-medium border transition-colors ' +
                (filter === f ? 'bg-brand text-white border-transparent' : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-50')
              }
            >
              {f}
            </button>
          ))}
        </div>
      </div>

      <div className="mt-4">
        <TableContainer>
          <table className="w-full min-w-[760px] border-collapse">
            <THead>
              <tr>
                <Th>Client</Th>
                <Th>Age band</Th>
                <Th>Initial deposit band</Th>
                <Th>State</Th>
                <Th>Last successful contact</Th>
              </tr>
            </THead>
            <tbody>
              {visible.map((c) => (
                <Tr key={c.id}>
                  <Td>
                    <Link to={`/app/outreach/clients/${c.id}`} className="text-sm font-medium text-ink hover:underline">
                      {c.name}
                    </Link>
                    <div className="text-xs font-mono tnum text-slate-400">{c.id}</div>
                  </Td>
                  <Td className="text-sm text-slate-600">{c.ageBand}</Td>
                  <Td className="text-sm font-mono tnum text-slate-600">{c.initialDepositBand}</Td>
                  <Td>
                    <StateBadge state={c.state} />
                  </Td>
                  <Td className="text-sm font-mono tnum text-slate-500">
                    {c.lastSuccessfulContact ? formatDate(c.lastSuccessfulContact) : 'Never contacted'}
                  </Td>
                </Tr>
              ))}
              {visible.length === 0 && (
                <tr>
                  <td colSpan={5} className="px-4 py-10 text-center text-sm text-slate-400">
                    No clients match this filter.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </TableContainer>
      </div>
    </AppShell>
  );
}

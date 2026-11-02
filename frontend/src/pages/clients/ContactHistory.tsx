import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { ApiError } from '@/api/http';
import { outreach } from '@/api/outreach';
import type { Attempt } from '@/api/outreachTypes';
import { Pill } from '@/components/ui/Badge';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { EmptyState, ErrorPanel } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { formatDateTime } from '@/lib/format';
import { accents, label } from '@/lib/outreachLabels';

const columns: Column<Attempt>[] = [
  {
    key: 'when',
    header: 'When (SGT)',
    hideOnCard: true,
    cell: (a) => <span className="font-mono text-xs text-ink-muted tnum">{formatDateTime(a.occurredAt)}</span>,
  },
  { key: 'how', header: 'How', cell: (a) => (a.direction === 'INBOUND' ? `${label(a.channel)} from the client` : label(a.channel)) },
  {
    key: 'outcome',
    header: 'Outcome',
    cell: (a) => (
      <Pill tone={accents[a.outcome] ?? 'slate'} mono={false}>
        {label(a.outcome)}
      </Pill>
    ),
  },
  {
    key: 'notes',
    header: 'Notes',
    cell: (a) => (a.notes ? <span className="line-clamp-2 whitespace-pre-wrap break-words">{a.notes}</span> : '—'),
  },
];

/** Every time this client was reached or tried, as recorded from Client Memory's follow-ups. */
export function ContactHistory({ clientId }: { clientId: string }) {
  const [page, setPage] = useState(0);
  const attempts = useQuery({
    queryKey: ['outreach', 'client', clientId, 'attempts', page],
    queryFn: () => outreach.attempts(clientId, { page, size: 10 }),
    retry: false,
  });
  // Outreach answers 404 when the Agent may not see this client, which shows as no history. A 503 (Client Management
  // unavailable) is an error.
  const unknown = attempts.error instanceof ApiError && attempts.error.status === 404;
  if (attempts.isError && !unknown) return <ErrorPanel error={attempts.error} onRetry={() => void attempts.refetch()} />;
  const data = attempts.data;
  return (
    <DataTable
      caption="Contact history"
      columns={columns}
      rows={data?.items ?? []}
      rowKey={(a) => a.attemptId}
      loading={attempts.isPending}
      cardTitle={(a) => <span className="font-mono text-xs text-ink-muted">{formatDateTime(a.occurredAt)}</span>}
      empty={
        <EmptyState title="No contact yet" message="Calls, emails, messages and meetings you record from Client Memory appear here." />
      }
      footer={
        data && data.page.totalElements > 0 ? (
          <Pagination
            noun="contacts"
            page={data.page.page}
            size={data.page.size}
            totalPages={data.page.totalPages}
            totalItems={data.page.totalElements}
            onPage={setPage}
          />
        ) : null
      }
    />
  );
}

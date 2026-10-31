import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { CATEGORY_LABEL, STATUS_LABEL, type CaseStatus, CASE_STATUSES } from '@/api/clientRequests';
import { useCasesApi } from '@/api/useCasesApi';
import { TopBar } from '@/components/layout/TopBarSlot';
import { MeetingNotesCard } from '@/components/cases/MeetingNotesCard';
import { Card, DataRow, PageHeader } from '@/components/ui/Card';
import { DataTable } from '@/components/ui/DataTable';
import { EmptyState, ErrorPanel, PageSkeleton } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { Pill } from '@/components/ui/Badge';
import { formatDateTime, formatRelative } from '@/lib/format';
import { FilterSelect } from '../CaseInboxPage';
import { useAgentDirectory } from '../team/useAgentDirectory';

/** The assigned agent's name from the staff directory, which uses User Management ids as cases now do. */
function useAgentName() {
  const directory = useAgentDirectory();
  return (userId: string) => {
    if (directory.isPending) return '…';
    const user = directory.data?.find((u) => u.id === userId);
    return user ? `${user.firstName} ${user.lastName}` : 'Former agent';
  };
}

export function AdminCaseInboxPage() {
  const api = useCasesApi();
  const agentName = useAgentName();
  const [page, setPage] = useState(0);
  const [status, setStatus] = useState<CaseStatus | ''>('');
  const list = useQuery({
    queryKey: ['admin-cases', page, status],
    queryFn: () => api.list({ page, size: 20, status: status || undefined }),
  });
  return (
    <>
      <TopBar crumbs={[{ label: 'Smart Case Desk' }]} />
      <PageHeader title="Request inbox" description="Read-only oversight of requests for clients in your legal entity." />
      <div className="mb-3 flex flex-wrap items-center gap-2">
        <FilterSelect
          label="Status"
          value={status}
          onChange={(value) => {
            setStatus(value as CaseStatus | '');
            setPage(0);
          }}
          options={[{ value: '', label: 'Any status' }, ...CASE_STATUSES.map((value) => ({ value, label: STATUS_LABEL[value] }))]}
        />
      </div>
      {list.isError ? (
        <ErrorPanel error={list.error} onRetry={() => void list.refetch()} />
      ) : (
        <DataTable
          caption="Smart Case Desk requests"
          rows={list.data?.items ?? []}
          rowKey={(c) => c.caseNumber}
          cardTitle={(c) => (
            <Link to={`/app/cases/${c.caseNumber}`}>
              {c.caseNumber} · {c.clientName}
            </Link>
          )}
          loading={list.isPending}
          columns={[
            {
              key: 'request',
              header: 'Request',
              cell: (c) => (
                <div className="min-w-0">
                  <Link className="block truncate font-medium text-ink hover:underline" to={`/app/cases/${c.caseNumber}`}>
                    {c.subject || c.details}
                  </Link>
                  <div className="truncate text-xs text-ink-muted">
                    {c.clientName} · <span className="font-mono">{c.caseNumber}</span>
                  </div>
                </div>
              ),
            },
            { key: 'category', header: 'Category', cell: (c) => CATEGORY_LABEL[c.category] },
            { key: 'status', header: 'Status', cell: (c) => STATUS_LABEL[c.status] },
            { key: 'agent', header: 'Agent', cell: (c) => agentName(c.assignedUserId) },
            {
              key: 'updated',
              header: 'Updated',
              cell: (c) => (
                <span className="text-ink-secondary tnum" title={formatDateTime(c.updatedAt)}>
                  {formatRelative(c.updatedAt)}
                </span>
              ),
            },
          ]}
          empty={<EmptyState title="No requests" message="Stored requests for accessible clients will appear here." />}
          footer={
            list.data &&
            list.data.page.totalElements > 0 && (
              <Pagination
                noun="requests"
                page={page}
                size={20}
                totalItems={list.data.page.totalElements}
                totalPages={list.data.page.totalPages}
                onPage={setPage}
              />
            )
          }
        />
      )}
    </>
  );
}

export function AdminCaseDetailPage() {
  const { caseId = '' } = useParams();
  const api = useCasesApi();
  const agentName = useAgentName();
  const result = useQuery({ queryKey: ['admin-case', caseId], queryFn: () => api.get(caseId) });
  if (result.isPending) return <PageSkeleton />;
  if (result.isError) return <ErrorPanel error={result.error} onRetry={() => void result.refetch()} />;
  const { requestCase: c, requirements, messages, timeline, attachments } = result.data;
  return (
    <>
      <TopBar crumbs={[{ label: 'Smart Case Desk', to: '/app/cases/inbox' }, { label: c.caseNumber }]} />
      <PageHeader
        title={c.subject || c.caseNumber}
        description={c.clientName}
        badges={<Pill tone="slate">{STATUS_LABEL[c.status]}</Pill>}
      />
      <div className="grid gap-4 lg:grid-cols-2">
        <Card className="p-5">
          <h2 className="mb-3 text-sm font-semibold">Request</h2>
          <dl>
            <DataRow label="Category">{CATEGORY_LABEL[c.category]}</DataRow>
            <DataRow label="Client">
              <Link to={`/app/clients/${c.clientRef}`}>{c.clientName}</Link>
            </DataRow>
            <DataRow label="Assigned Agent">{agentName(c.assignedUserId)}</DataRow>
            <DataRow label="Updated">{formatDateTime(c.updatedAt)}</DataRow>
          </dl>
          <p className="mt-4 whitespace-pre-wrap text-sm">{c.details}</p>
        </Card>
        <Card className="p-5">
          <h2 className="mb-3 text-sm font-semibold">Requirements</h2>
          {requirements.map((r) => (
            <div key={r.code} className="border-b border-line py-3 text-sm">
              <p className="font-medium">
                {r.label} · {r.status}
              </p>
              <p className="mt-1 text-ink-secondary">{r.note || r.guidance}</p>
            </div>
          ))}
          {attachments.map((file) => (
            <p key={file.id} className="mt-2 text-sm">
              {file.filename} · {file.mimeType}
            </p>
          ))}
          <p className="mt-3 text-xs text-ink-secondary">
            {attachments.length} stored attachment records. Mailbox downloads and document processing are restricted to Agents.
          </p>
        </Card>
        <Card className="p-5">
          <h2 className="mb-3 text-sm font-semibold">Messages</h2>
          {messages.length === 0 && <p className="text-sm text-ink-secondary">No stored messages.</p>}
          {messages.map((m) => (
            <article key={m.id} className="border-b border-line py-3">
              <p className="text-xs text-ink-secondary">
                {m.direction} · {formatDateTime(m.occurredAt)}
              </p>
              <p className="mt-2 whitespace-pre-wrap text-sm">{m.body}</p>
            </article>
          ))}
        </Card>
        <Card className="p-5">
          <h2 className="mb-3 text-sm font-semibold">Activity</h2>
          {timeline.map((event, index) => (
            <div key={`${event.occurredAt}-${index}`} className="border-b border-line py-3 text-sm">
              <p>
                {event.type.replaceAll('_', ' ')} · {formatDateTime(event.occurredAt)}
              </p>
              <p className="mt-1 text-ink-secondary">{event.note}</p>
            </div>
          ))}
        </Card>
        <MeetingNotesCard caseNumber={c.caseNumber} clientName={c.clientName} readOnly />
      </div>
    </>
  );
}

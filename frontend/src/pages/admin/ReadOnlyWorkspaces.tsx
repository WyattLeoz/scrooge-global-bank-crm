import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { meetingCopilot } from '@/api/meetingCopilot';
import { CATEGORY_LABEL, STATUS_LABEL, type CaseStatus, CASE_STATUSES } from '@/api/clientRequests';
import { useCasesApi } from '@/api/useCasesApi';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Card, DataRow, PageHeader } from '@/components/ui/Card';
import { DataTable } from '@/components/ui/DataTable';
import { EmptyState, ErrorPanel, PageSkeleton } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { SelectField } from '@/components/ui/Field';
import { Pill } from '@/components/ui/Badge';
import { formatDateTime } from '@/lib/format';

export function AdminCaseInboxPage() {
  const api = useCasesApi();
  const [page, setPage] = useState(0);
  const [status, setStatus] = useState<CaseStatus | ''>('');
  const list = useQuery({
    queryKey: ['admin-cases', page, status],
    queryFn: () => api.list({ page, size: 20, status: status || undefined }),
  });
  return (
    <>
      <TopBar crumbs={[{ label: 'Client requests' }]} />
      <PageHeader title="Request inbox" description="Read-only oversight of requests for clients in your legal entity." />
      <div className="mb-4 max-w-xs">
        <SelectField
          label="Status"
          value={status}
          onChange={(e) => {
            setStatus(e.target.value as CaseStatus | '');
            setPage(0);
          }}
          options={[{ value: '', label: 'All statuses' }, ...CASE_STATUSES.map((value) => ({ value, label: STATUS_LABEL[value] }))]}
        />
      </div>
      {list.isError ? (
        <ErrorPanel error={list.error} onRetry={() => void list.refetch()} />
      ) : (
        <DataTable
          caption="Client requests"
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
              key: 'number',
              header: 'Request',
              cell: (c) => (
                <Link className="font-medium hover:underline" to={`/app/cases/${c.caseNumber}`}>
                  {c.caseNumber}
                </Link>
              ),
            },
            { key: 'client', header: 'Client', cell: (c) => c.clientName },
            { key: 'category', header: 'Category', cell: (c) => CATEGORY_LABEL[c.category] },
            { key: 'status', header: 'Status', cell: (c) => STATUS_LABEL[c.status] },
            { key: 'agent', header: 'Assigned Agent', cell: (c) => <span className="font-mono text-xs">{c.assignedAgentId}</span> },
            { key: 'updated', header: 'Updated', cell: (c) => formatDateTime(c.updatedAt) },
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
  const result = useQuery({ queryKey: ['admin-case', caseId], queryFn: () => api.get(caseId) });
  if (result.isPending) return <PageSkeleton />;
  if (result.isError) return <ErrorPanel error={result.error} onRetry={() => void result.refetch()} />;
  const { requestCase: c, requirements, messages, timeline, attachments } = result.data;
  return (
    <>
      <TopBar crumbs={[{ label: 'Client requests', to: '/app/cases/inbox' }, { label: c.caseNumber }]} />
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
            <DataRow label="Assigned Agent">{c.assignedAgentId}</DataRow>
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
      </div>
    </>
  );
}

export function AdminMeetingListPage() {
  const result = useQuery({ queryKey: ['meetings', 'admin-list'], queryFn: meetingCopilot.listMeetings });
  return (
    <>
      <TopBar crumbs={[{ label: 'Meeting prep' }]} />
      <PageHeader
        title="Meeting prep"
        description="Read existing meeting workspaces across Agents. Preparation and connector actions remain restricted to Agents."
      />
      {result.isError ? (
        <ErrorPanel error={result.error} onRetry={() => void result.refetch()} />
      ) : (
        <DataTable
          caption="Meeting workspaces"
          rows={result.data?.items ?? []}
          loading={result.isPending}
          rowKey={(m) => m.id}
          cardTitle={(m) => <Link to={`/app/meetings/${m.id}`}>{m.title}</Link>}
          columns={[
            {
              key: 'title',
              header: 'Meeting',
              cell: (m) => (
                <Link className="font-medium hover:underline" to={`/app/meetings/${m.id}`}>
                  {m.title}
                </Link>
              ),
            },
            { key: 'client', header: 'Client', cell: (m) => m.clientName || m.clientId || '—' },
            { key: 'time', header: 'Scheduled', cell: (m) => (m.prepOnly ? 'Prep workspace' : formatDateTime(m.scheduledStart)) },
          ]}
          empty={<EmptyState title="No meeting workspaces" message="Existing workspaces for accessible clients will appear here." />}
        />
      )}
    </>
  );
}

export function AdminMeetingDetailPage() {
  const { meetingId = '' } = useParams();
  const [selected, setSelected] = useState('');
  const meeting = useQuery({ queryKey: ['meetings', meetingId], queryFn: () => meetingCopilot.getMeeting(meetingId) });
  const chats = useQuery({
    queryKey: ['meetings', meetingId, 'chats'],
    queryFn: () => meetingCopilot.listChats(meetingId),
    enabled: meeting.isSuccess,
  });
  const snapshot = useQuery({
    queryKey: ['meetings', meetingId, 'snapshot'],
    queryFn: () => meetingCopilot.latestSnapshot(meetingId),
    enabled: meeting.isSuccess,
  });
  const chatId = chats.data?.items.find((c) => c.id === selected)?.id ?? chats.data?.items[0]?.id;
  const history = useQuery({
    queryKey: ['meetings', meetingId, 'chats', chatId, 'messages'],
    queryFn: () => meetingCopilot.history(meetingId, chatId!),
    enabled: !!chatId,
  });
  if (meeting.isPending) return <PageSkeleton />;
  if (meeting.isError) return <ErrorPanel error={meeting.error} onRetry={() => void meeting.refetch()} />;
  return (
    <>
      <TopBar crumbs={[{ label: 'Meeting prep', to: '/app/meetings' }, { label: meeting.data.title }]} />
      <PageHeader title={meeting.data.title} description="Stored conversations and documents · Read-only administrator access" />
      <div className="grid gap-4 lg:grid-cols-[1fr_2fr]">
        <Card className="p-5">
          <h2 className="mb-3 text-sm font-semibold">Conversations</h2>
          {chats.isError && <ErrorPanel error={chats.error} onRetry={() => void chats.refetch()} />}
          {chats.data?.items.length === 0 && <p className="text-sm text-ink-secondary">No stored conversations.</p>}
          {chats.data?.items.map((c) => (
            <button
              key={c.id}
              type="button"
              aria-pressed={chatId === c.id}
              onClick={() => setSelected(c.id)}
              className={`mb-2 block w-full rounded-lg border border-line p-3 text-left text-sm ${chatId === c.id ? 'bg-slate-100 font-medium' : ''}`}
            >
              {c.title}
            </button>
          ))}
          <h2 className="mt-6 mb-3 text-sm font-semibold">Stored context</h2>
          {snapshot.isError && <ErrorPanel error={snapshot.error} onRetry={() => void snapshot.refetch()} />}
          {snapshot.data?.items.length === 0 && <p className="text-sm text-ink-secondary">No context gathered yet.</p>}
          {snapshot.data?.items.map((item) => (
            <div key={item.id} className="mb-3 text-sm">
              <p className="font-medium">{item.sourceKind.replaceAll('_', ' ')}</p>
              <p className="mt-1 whitespace-pre-wrap text-ink-secondary">{item.content}</p>
            </div>
          ))}
          <h2 className="mt-6 mb-3 text-sm font-semibold">Documents</h2>
          {meeting.data.readiness.length === 0 && <p className="text-sm text-ink-secondary">No saved documents.</p>}
          {meeting.data.readiness.map((d) => (
            <Link key={d.documentId} className="mb-2 block text-sm underline" to={`/app/meetings/${meetingId}/documents/${d.documentId}`}>
              {d.kind.replaceAll('_', ' ')} · {d.status}
            </Link>
          ))}
        </Card>
        <Card className="p-5">
          <h2 className="mb-3 text-sm font-semibold">Messages</h2>
          {history.isPending && chatId && <p role="status">Loading messages…</p>}
          {history.isError && <ErrorPanel error={history.error} onRetry={() => void history.refetch()} />}
          {history.data?.items.length === 0 && <p className="text-sm text-ink-secondary">No stored messages.</p>}
          {history.data?.items.map((m) => (
            <article key={m.id} className="border-b border-line py-4">
              <p className="text-xs text-ink-secondary">
                {m.role} · {formatDateTime(m.createdAt)}
              </p>
              <p className="mt-2 whitespace-pre-wrap text-sm">{m.content}</p>
            </article>
          ))}
        </Card>
      </div>
    </>
  );
}

export function AdminMeetingDocumentPage() {
  const { documentId = '', meetingId = '' } = useParams();
  const result = useQuery({ queryKey: ['document', documentId], queryFn: () => meetingCopilot.getDocument(documentId) });
  const sources = useQuery({
    queryKey: ['document', documentId, 'sources'],
    queryFn: () => meetingCopilot.documentSources(documentId),
    enabled: result.isSuccess && result.data.meetingId === meetingId,
  });
  if (result.isPending) return <PageSkeleton />;
  if (result.isError) return <ErrorPanel error={result.error} onRetry={() => void result.refetch()} />;
  if (result.data.meetingId !== meetingId)
    return <EmptyState title="Document unavailable" message="This document belongs to a different meeting workspace." />;
  return (
    <>
      <TopBar
        crumbs={[
          { label: 'Meeting prep', to: '/app/meetings' },
          { label: 'Meeting', to: `/app/meetings/${meetingId}` },
          { label: 'Document' },
        ]}
      />
      <PageHeader
        title={result.data.kind.replaceAll('_', ' ')}
        description={`Read-only · Version ${result.data.version}`}
        badges={<Pill tone="slate">{result.data.status}</Pill>}
      />
      <Card className="p-6">
        <p className="whitespace-pre-wrap text-sm leading-relaxed">{result.data.body}</p>
      </Card>
      <Card className="mt-4 p-5">
        <h2 className="mb-3 text-sm font-semibold">Sources</h2>
        {sources.isError && <ErrorPanel error={sources.error} onRetry={() => void sources.refetch()} />}
        {sources.data?.items.length === 0 && <p className="text-sm text-ink-secondary">No stored source references.</p>}
        {sources.data?.items.map((source) => (
          <p key={source.id} className="mb-2 text-sm">
            {source.title || source.sourceKind} · {source.sourceRef}
          </p>
        ))}
      </Card>
    </>
  );
}

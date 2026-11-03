import type { ReactNode } from 'react';
import { useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ShieldCheck } from 'lucide-react';
import { ApiError } from '@/api/http';
import { clientManagement } from '@/api/clientManagement';
import { userManagement } from '@/api/userManagement';
import { AuditRecordTable } from '@/components/audit/AuditRecord';
import { TopBar } from '@/components/layout/TopBarSlot';
import { OutcomePill, statusLabel } from '@/components/ui/Badge';
import { Card, PageHeader } from '@/components/ui/Card';
import { CopyId, ErrorPanel, Notice, PageSkeleton } from '@/components/ui/misc';
import { formatDateTime } from '@/lib/format';
import { Actor, ServiceChip, useActorDirectory } from './shared';

/** Shared-log actions for which Client Management shows an Appendix 2 audit log entry. */
const CLIENT_RECORD_ACTIONS = new Set(['CLIENT_CREATED', 'CLIENT_READ', 'CLIENT_UPDATED', 'CLIENT_DELETED', 'CLIENT_VERIFIED']);

export function AuditEventPage() {
  const { eventId = '' } = useParams();
  const lookup = useActorDirectory();
  const event = useQuery({ queryKey: ['audit', 'event', eventId], queryFn: () => userManagement.getAuditEvent(eventId) });
  const isClientRecord =
    event.data?.sourceService === 'CLIENT_MANAGEMENT' && event.data.clientId != null && CLIENT_RECORD_ACTIONS.has(event.data.action);
  const record = useQuery({
    queryKey: ['audit', 'record', eventId],
    queryFn: () => clientManagement.auditRecord(eventId),
    enabled: isClientRecord,
  });
  // An older Client Management has no entry for a read, nor for some older events; the shared event still shows.
  const noRecord = record.error instanceof ApiError && record.error.status === 404;

  if (event.isPending) return <PageSkeleton />;
  if (event.isError) {
    return (
      <>
        <TopBar crumbs={[{ label: 'Audit log', to: '/app/audit' }, { label: 'Unavailable' }]} />
        <ErrorPanel error={event.error} onRetry={() => void event.refetch()} />
      </>
    );
  }
  const e = event.data;
  const id = (value: string | null) => (value ? <CopyId id={value} /> : <span className="text-ink-muted">—</span>);

  const rows: Array<[string, ReactNode]> = [
    ['Event ID', id(e.eventId)],
    ['Occurred at (SGT)', <span className="font-mono text-xs tnum">{formatDateTime(e.occurredAt)}</span>],
    ['Source service', <ServiceChip service={e.sourceService} />],
    ['Legal entity', <span className="font-mono text-xs">{e.legalEntityId}</span>],
    ['Action', <span className="font-mono text-xs font-semibold">{e.action}</span>],
    ['Outcome', <OutcomePill outcome={e.outcome} />],
    ['Reason code', e.reasonCode ? <span className="font-mono text-xs">{e.reasonCode}</span> : <span className="text-ink-muted">—</span>],
    ['Origin', e.origin ? <span className="font-mono text-xs">{e.origin}</span> : <span className="text-ink-muted">—</span>],
    [
      'Actor',
      <span className="flex items-center justify-end gap-2">
        <Actor actorId={e.actorId} lookup={lookup} />
        {id(e.actorId)}
      </span>,
    ],
    ['User', id(e.userId)],
    ['Client', id(e.clientId)],
    ['Account', id(e.accountId)],
    ['Transaction', id(e.transactionId ?? null)],
    ['Case', id(e.caseId ?? null)],
    ['Correlation ID', id(e.correlationId)],
  ];
  const details = Object.entries(e.details ?? {});

  return (
    <>
      <TopBar crumbs={[{ label: 'Audit log', to: '/app/audit' }, { label: statusLabel(e.action) }]} />
      <PageHeader
        title={statusLabel(e.action)}
        badges={<OutcomePill outcome={e.outcome} />}
        description={`Recorded by ${e.sourceService.toLowerCase().replace('_', ' ')}`}
      />
      <div className="max-w-3xl space-y-4">
        <Card>
          <dl className="divide-y divide-line-subtle">
            {rows.map(([label, value]) => (
              <div key={label} className="flex items-center justify-between gap-4 px-5 py-3 text-[13px]">
                <dt className="shrink-0 text-ink-secondary">{label}</dt>
                <dd className="min-w-0 text-right text-ink">{value}</dd>
              </div>
            ))}
          </dl>
        </Card>
        {details.length > 0 && (
          <Card>
            <h2 className="border-b border-line px-5 py-3 text-sm font-semibold text-ink">Details</h2>
            <dl className="divide-y divide-line-subtle">
              {details.map(([label, value]) => (
                <div key={label} className="flex items-center justify-between gap-4 px-5 py-3 text-[13px]">
                  <dt className="shrink-0 text-ink-secondary">{label}</dt>
                  <dd className="min-w-0 break-all text-right font-mono text-xs text-ink">{String(value)}</dd>
                </div>
              ))}
            </dl>
          </Card>
        )}
        {isClientRecord && !noRecord && (
          <Card>
            <h2 className="border-b border-line px-5 py-3 text-sm font-semibold text-ink">Client audit log entry</h2>
            {record.isPending ? (
              <p className="px-5 py-3 text-[13px] text-ink-muted">Decrypting entry…</p>
            ) : record.isError ? (
              <div className="p-5">
                <ErrorPanel error={record.error} onRetry={() => void record.refetch()} />
              </div>
            ) : (
              <AuditRecordTable record={record.data} />
            )}
          </Card>
        )}
        <Notice icon={<ShieldCheck className="size-4" />}>
          This event is read-only. For client changes, Client Management decrypts the before and after values for administrators, and each
          view of them is itself recorded in the audit log.
        </Notice>
      </div>
    </>
  );
}

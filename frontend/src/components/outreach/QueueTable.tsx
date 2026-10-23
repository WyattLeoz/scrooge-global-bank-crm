import { Link } from 'react-router-dom';
import type { QueueItem } from '@/api/outreachTypes';
import { formatDateTime, formatRelative } from '@/lib/format';
import { Button } from '@/components/ui/Button';
import { EmptyState } from '@/components/ui/misc';
import { PriorityCell, Status } from './shared';
export function QueueTable({ items, onLog }: { items: QueueItem[]; onLog: (item: QueueItem) => void }) {
  if (!items.length) return <EmptyState title="Nothing due. Your queue is clear." message="Try another filter or return later." />;
  return (
    <div className="outreach-table">
      <table>
        <caption className="sr-only">Ranked outreach queue</caption>
        <thead>
          <tr>
            {['Client', 'Why', 'Campaign', 'Priority', 'Attempts', 'Last attempt', 'Action'].map((h) => (
              <th scope="col" key={h}>
                {h}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {items.map((row) => (
            <tr key={row.itemId}>
              <td data-label="Client">
                <Link className="font-semibold text-ink hover:underline" to={`/app/outreach/clients/${row.client.clientId}`}>
                  {row.client.displayName}
                </Link>
                <p className="my-1 text-xs text-ink-secondary">{row.client.ageBand}</p>
                <Status value={row.client.engagementState} />
              </td>
              <td data-label="Why">
                <p>{row.whyInQueue}</p>
                {row.overdue && <span className="text-xs font-semibold text-rose-600">Overdue</span>}
                {row.membershipStatus && <Status value={row.membershipStatus} />}{' '}
                {row.availableFrom && <p className="font-mono text-xs">Available from {formatDateTime(row.availableFrom)}</p>}
              </td>
              <td data-label="Campaign">
                {row.campaign?.name ?? '—'}
                {row.alsoEligibleFor.length > 0 && (
                  <p className="mt-1 text-xs text-ink-secondary">Also in: {row.alsoEligibleFor.map((c) => c.name).join(', ')}</p>
                )}
              </td>
              <td data-label="Priority">
                <PriorityCell priority={row.priority} />
              </td>
              <td data-label="Attempts" className="font-mono tnum">
                {row.attemptsUsed}/{row.attemptCap}
              </td>
              <td data-label="Last attempt" className="text-xs">
                {row.lastAttemptAt ? formatRelative(row.lastAttemptAt) : '—'}
              </td>
              <td>
                {(!row.membershipStatus || row.membershipStatus === 'ELIGIBLE') && (
                  <Button size="sm" disabled={!row.allowedChannels.length} onClick={() => onLog(row)}>
                    Log attempt
                  </Button>
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

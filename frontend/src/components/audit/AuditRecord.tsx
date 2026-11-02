import type { ClientAuditRecord } from '@/api/types';

/** Splits a "|"-joined audit field, honouring backslash escapes. */
export function splitAuditField(value: string): string[] {
  const parts: string[] = [];
  let current = '';
  for (let i = 0; i < value.length; i++) {
    const ch = value[i];
    if (ch === '\\' && i + 1 < value.length) {
      current += value[++i];
    } else if (ch === '|') {
      parts.push(current);
      current = '';
    } else {
      current += ch;
    }
  }
  parts.push(current);
  return parts;
}

/** Operations with an attribute table: each changed field, or the Client ID for a create, read or delete. An older update may have none. */
const RECORD_OPERATIONS: ReadonlySet<ClientAuditRecord['operation']> = new Set(['CREATE', 'READ', 'UPDATE', 'DELETE', 'VERIFY']);

function changesOf(record: ClientAuditRecord) {
  const before = splitAuditField(record.beforeValue);
  const after = splitAuditField(record.afterValue);
  return splitAuditField(record.attributeName).map((attribute, i) => ({
    attribute,
    before: before[i] ?? '',
    after: after[i] ?? '',
  }));
}

/** Compact before/after list for activity tables. */
export function AuditRecordChanges({ record }: { record: ClientAuditRecord | null }) {
  if (!record) return <span className="text-ink-muted">—</span>;
  // A create, read or delete names only the client, which the row already shows.
  if ((record.operation !== 'UPDATE' && record.operation !== 'VERIFY') || !record.attributeName)
    return <span className="text-ink-muted">Client record</span>;
  return (
    <ul className="space-y-0.5 text-xs">
      {changesOf(record).map((c) => (
        <li key={c.attribute}>
          <span className="font-medium text-ink">{c.attribute}</span>{' '}
          <span className="font-mono text-ink-muted line-through">{c.before || '∅'}</span> <span aria-hidden>→</span>{' '}
          <span className="font-mono text-ink">{c.after || '∅'}</span>
        </li>
      ))}
    </ul>
  );
}

/** The full audit log entry: operation, attribute names, before/after values, agent, client and time. */
export function AuditRecordTable({ record }: { record: ClientAuditRecord }) {
  const rows: Array<[string, string]> = [
    ['Operation', record.operation],
    ['Attribute name', record.attributeName],
    ['Before value', record.beforeValue],
    ['After value', record.afterValue],
    ['Agent ID', record.agentId],
    ['Client ID', record.clientId],
    ['Date time (ISO 8601)', record.dateTime],
  ];
  if (record.reason) rows.push(['Reason', record.reason]);
  return (
    <div>
      <dl className="divide-y divide-line-subtle">
        {rows.map(([label, value]) => (
          // Values are long codes shown in full, so on a phone each one takes the row's width under its label.
          <div key={label} className="flex flex-col gap-0.5 px-5 py-3 text-[13px] sm:flex-row sm:items-center sm:justify-between sm:gap-4">
            <dt className="shrink-0 text-ink-secondary">{label}</dt>
            <dd className="min-w-0 break-all font-mono text-xs text-ink sm:text-right">{value || '—'}</dd>
          </div>
        ))}
      </dl>
      {RECORD_OPERATIONS.has(record.operation) && !record.attributeName && (
        <p className="border-t border-line px-5 py-3 text-[13px] text-ink-muted">No field values were recorded for this event.</p>
      )}
      {RECORD_OPERATIONS.has(record.operation) && record.attributeName && (
        <table className="w-full border-t border-line text-left text-[13px]">
          <caption className="sr-only">Field values before and after</caption>
          <thead className="text-xs text-ink-secondary">
            <tr>
              <th scope="col" className="px-5 py-2 font-medium">
                Attribute
              </th>
              <th scope="col" className="px-5 py-2 font-medium">
                Before
              </th>
              <th scope="col" className="px-5 py-2 font-medium">
                After
              </th>
            </tr>
          </thead>
          <tbody className="divide-y divide-line-subtle">
            {changesOf(record).map((c) => (
              <tr key={c.attribute}>
                <th scope="row" className="px-5 py-2 font-medium text-ink">
                  {c.attribute}
                </th>
                <td className="px-5 py-2 font-mono text-xs text-ink-secondary">{c.before || '—'}</td>
                <td className="px-5 py-2 font-mono text-xs text-ink">{c.after || '—'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </div>
  );
}

import type { ReactNode } from 'react';

export interface Column<T> {
  key: string;
  header: string;
  cell: (row: T) => ReactNode;
  align?: 'left' | 'right';
  className?: string;
  /** Hidden from the stacked mobile card (e.g. it is already the card title). */
  hideOnCard?: boolean;
  /** Drops the column from the desktop table on narrower screens. */
  hideBelow?: 'xl' | '2xl';
}

// Spreadsheet-style grid: hairline rules between columns, none before the first.
const cell = 'px-3 border-l border-line-subtle first:border-l-0';

function visibility<T>(c: Column<T>) {
  if (c.hideBelow === 'xl') return 'hidden xl:table-cell';
  return c.hideBelow === '2xl' ? 'hidden 2xl:table-cell' : '';
}

interface DataTableProps<T> {
  caption: string;
  columns: Column<T>[];
  rows: T[];
  rowKey: (row: T) => string;
  cardTitle: (row: T) => ReactNode;
  cardAction?: (row: T) => ReactNode;
  footer?: ReactNode;
  empty?: ReactNode;
  loading?: boolean;
}

/** Dense table on desktop; stacked record cards below the md breakpoint. */
export function DataTable<T>({ caption, columns, rows, rowKey, cardTitle, cardAction, footer, empty, loading }: DataTableProps<T>) {
  return (
    <div className="overflow-hidden border-y border-line bg-white">
      <div className="hidden overflow-x-auto md:block">
        <table className="w-full border-collapse text-left">
          <caption className="sr-only">{caption}</caption>
          <thead>
            <tr className="border-b border-line bg-subtle">
              {columns.map((c) => (
                <th
                  key={c.key}
                  scope="col"
                  className={`${cell} py-2 text-xs font-medium whitespace-nowrap text-ink-muted ${
                    c.align === 'right' ? 'text-right' : ''
                  } ${visibility(c)}`}
                >
                  {c.header}
                </th>
              ))}
            </tr>
          </thead>
          <tbody aria-busy={loading || undefined}>
            {loading
              ? Array.from({ length: 5 }, (_, i) => (
                  <tr key={i} className="h-12 border-b border-line-subtle">
                    {columns.map((c) => (
                      <td key={c.key} className={`${cell} ${visibility(c)}`}>
                        <div className="h-3 w-3/4 animate-pulse rounded bg-slate-100" />
                      </td>
                    ))}
                  </tr>
                ))
              : rows.map((row) => (
                  <tr key={rowKey(row)} className="h-12 border-b border-line-subtle transition-colors last:border-b-0 hover:bg-slate-50">
                    {columns.map((c) => (
                      <td
                        key={c.key}
                        className={`${cell} py-2 text-[13px] text-ink-secondary ${c.align === 'right' ? 'text-right' : ''} ${visibility(c)} ${c.className ?? ''}`}
                      >
                        {c.cell(row)}
                      </td>
                    ))}
                  </tr>
                ))}
          </tbody>
        </table>
      </div>

      <ul className="divide-y divide-slate-100 md:hidden" aria-label={caption} aria-busy={loading || undefined}>
        {loading
          ? Array.from({ length: 3 }, (_, i) => (
              <li key={i} className="p-4">
                <div className="h-3 w-1/2 animate-pulse rounded bg-slate-100" />
              </li>
            ))
          : rows.map((row) => (
              <li key={rowKey(row)} className="space-y-2 p-4">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">{cardTitle(row)}</div>
                  {cardAction?.(row)}
                </div>
                <dl className="grid grid-cols-2 gap-x-4 gap-y-2">
                  {columns
                    .filter((c) => !c.hideOnCard)
                    .map((c) => (
                      <div key={c.key} className="min-w-0">
                        <dt className="text-xs font-medium text-ink-muted">{c.header}</dt>
                        <dd className="mt-0.5 truncate text-[13px] text-ink-secondary">{c.cell(row)}</dd>
                      </div>
                    ))}
                </dl>
              </li>
            ))}
      </ul>

      {!loading && rows.length === 0 && empty}
      {footer}
    </div>
  );
}

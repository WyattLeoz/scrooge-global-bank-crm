import type { HTMLAttributes, ThHTMLAttributes, TdHTMLAttributes } from 'react';
import clsx from 'clsx';

// Spreadsheet-style grid: a tinted header band and hairline column rules between cells.
export function TableContainer({ className, ...props }: HTMLAttributes<HTMLDivElement>) {
  return <div className={clsx('border-y border-line overflow-x-auto bg-white', className)} {...props} />;
}

export function THead({ className, ...props }: HTMLAttributes<HTMLTableSectionElement>) {
  return <thead className={clsx('bg-subtle border-b border-line', className)} {...props} />;
}

export function Th({ className, ...props }: ThHTMLAttributes<HTMLTableCellElement>) {
  return (
    <th
      className={clsx('text-xs font-medium text-ink-muted py-2 px-3 text-left border-l border-line-subtle first:border-l-0', className)}
      {...props}
    />
  );
}

export function Tr({ className, ...props }: HTMLAttributes<HTMLTableRowElement>) {
  return <tr className={clsx('h-11 border-b border-line-subtle hover:bg-slate-50 transition-colors', className)} {...props} />;
}

export function Td({ className, ...props }: TdHTMLAttributes<HTMLTableCellElement>) {
  return <td className={clsx('px-3 py-2 align-middle border-l border-line-subtle first:border-l-0', className)} {...props} />;
}

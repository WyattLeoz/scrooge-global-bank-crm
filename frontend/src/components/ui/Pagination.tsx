import { ChevronLeft, ChevronRight } from 'lucide-react';
import { Button } from './Button';

interface PaginationProps {
  page: number;
  totalPages: number;
  totalItems: number;
  size: number;
  onPage: (page: number) => void;
  noun: string;
  /** False when totalItems is only a lower bound, so no overall count or page total is shown. */
  exactTotal?: boolean;
}

export function Pagination({ page, totalPages, totalItems, size, onPage, noun, exactTotal = true }: PaginationProps) {
  const pages = Math.max(1, totalPages);
  const from = totalItems === 0 ? 0 : page * size + 1;
  const to = Math.min(totalItems, (page + 1) * size);
  return (
    <nav
      aria-label={`${noun} pagination`}
      className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-200 px-4 py-3"
    >
      <p className="text-xs text-ink-secondary tnum">
        Showing{' '}
        <span className="font-semibold text-ink">
          {from}–{to}
        </span>
        {exactTotal ? (
          <>
            {' '}
            of <span className="font-semibold text-ink">{totalItems.toLocaleString('en-SG')}</span>
          </>
        ) : null}{' '}
        {noun}
      </p>
      <div className="flex items-center gap-3">
        <span className="font-mono text-xs text-ink-secondary tnum" aria-live="polite">
          Page {page + 1}
          {exactTotal ? ` of ${pages}` : ''}
        </span>
        <Button size="sm" onClick={() => onPage(page - 1)} disabled={page <= 0} icon={<ChevronLeft className="size-3.5" />}>
          Previous
        </Button>
        <Button size="sm" onClick={() => onPage(page + 1)} disabled={page + 1 >= pages}>
          Next
          <ChevronRight className="size-3.5" />
        </Button>
      </div>
    </nav>
  );
}

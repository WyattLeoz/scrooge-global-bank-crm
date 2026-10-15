import type { ReactNode } from 'react';
import type { DocumentStatus } from '@/api/types';
import type { Tone } from '@/components/ui/Badge';

/** Maps service readiness to human-readable labels without changing the API enum. */
export function documentStatus(status: DocumentStatus): { label: string; tone: Tone } {
  const labels: Record<DocumentStatus, string> = {
    NOT_GENERATED: 'Not generated',
    GENERATING: 'Generating',
    READY_FOR_REVIEW: 'Ready for review',
    NEEDS_REVIEW: 'Needs review',
    APPROVED: 'Ready to share',
    GENERATION_FAILED: 'Generation failed',
  };
  return {
    label: labels[status],
    tone:
      status === 'APPROVED'
        ? 'emerald'
        : status === 'GENERATION_FAILED'
          ? 'rose'
          : status === 'READY_FOR_REVIEW' || status === 'NEEDS_REVIEW'
            ? 'amber'
            : 'slate',
  };
}

/** Displays the service's headings, bullets and plain text without interpreting HTML. */
export function DocumentContent({ body }: { body: string }) {
  const blocks: ReactNode[] = [];
  let listBuffer: string[] = [];
  const flushList = (key: string) => {
    if (listBuffer.length === 0) return;
    blocks.push(
      <ul key={key} className="ml-4 list-disc space-y-1 text-[13px] text-ink-secondary">
        {listBuffer.map((item) => (
          <li key={item}>{item}</li>
        ))}
      </ul>,
    );
    listBuffer = [];
  };
  body.split('\n').forEach((line, i) => {
    const trimmed = line.trim();
    if (trimmed.startsWith('## ')) {
      flushList(`list-${i}`);
      blocks.push(
        <h3 key={i} className="mt-5 text-sm font-semibold text-ink first:mt-0">
          {trimmed.slice(3)}
        </h3>,
      );
    } else if (trimmed.startsWith('- ')) {
      listBuffer.push(trimmed.slice(2));
    } else if (trimmed === '') {
      flushList(`list-${i}`);
    } else {
      flushList(`list-${i}`);
      blocks.push(
        <p key={i} className="text-[13px] text-ink-secondary">
          {trimmed}
        </p>,
      );
    }
  });
  flushList('list-end');
  return <div className="space-y-2 break-words leading-relaxed">{blocks}</div>;
}

import { Landmark } from 'lucide-react';

export function BrandIcon({ size = 'size-9' }: { size?: string }) {
  return (
    <span
      className={`inline-flex shrink-0 items-center justify-center rounded-md border border-line bg-white text-ink ${size}`}
      aria-hidden="true"
    >
      <Landmark className="size-4" />
    </span>
  );
}
